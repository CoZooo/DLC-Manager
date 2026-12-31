use super::*;
use std::fs;
use tempfile::TempDir;
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
};

async fn host() -> (TempDir, SocketAddr) {
    let temp = tempfile::tempdir().unwrap();
    let root = temp.path().join("public");
    fs::create_dir_all(root.join("pack")).unwrap();
    fs::create_dir(root.join(".private")).unwrap();
    fs::write(root.join("releases.dc"), "root").unwrap();
    fs::write(root.join("pack/releases.dc"), "pack").unwrap();
    fs::write(root.join("pack/a b.zip"), "0123456789").unwrap();
    fs::write(root.join("empty.zip"), "").unwrap();
    fs::write(root.join(".private/file"), "hidden").unwrap();
    fs::write(temp.path().join("outside"), "not public").unwrap();
    let dir = Dir::open_ambient_dir(root, ambient_authority()).unwrap();
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap();
    tokio::spawn(serve(listener, Arc::new(dir)));
    (temp, address)
}

async fn request(
    address: SocketAddr,
    line: &str,
    headers: &str,
    code: u16,
    expected: &str,
) -> String {
    let mut client = TcpStream::connect(address).await.unwrap();
    let data = format!("{line} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n{headers}\r\n");
    client.write_all(data.as_bytes()).await.unwrap();
    let mut response = String::new();
    client.read_to_string(&mut response).await.unwrap();
    let (head, body) = response.split_once("\r\n\r\n").unwrap();
    assert!(
        head.starts_with(&format!("HTTP/1.1 {code} ")),
        "{line}: {head}"
    );
    assert_eq!(body, expected, "{line}: {head}");
    head.to_owned()
}

#[tokio::test]
async fn serves_indexes_without_synthesizing_a_git_api() {
    let (_dir, addr) = host().await;
    request(addr, "GET /health", "", 200, "ok\n").await;
    request(addr, "GET /", "", 200, "root").await;
    request(addr, "GET /pack/", "", 200, "pack").await;
    let head = request(addr, "HEAD /pack/releases.dc?x=1", "", 200, "").await;
    assert!(head.contains("content-length: 4\r\n"));
    request(addr, "GET /api/v5/repos/owner/pack/releases", "", 404, "").await;
    request(
        addr,
        "GET /api/v4/projects/owner%2Fpack/releases",
        "",
        404,
        "",
    )
    .await;
}

#[tokio::test]
async fn supports_cache_validation_and_resuming_downloads() {
    let (_dir, addr) = host().await;
    let get = "GET /pack/a%20b.zip";
    let head = request(addr, get, "", 200, "0123456789").await;
    assert!(head.contains("content-type: application/zip"));
    let tag = head
        .lines()
        .find_map(|line| line.strip_prefix("etag: "))
        .unwrap();
    request(addr, get, &format!("If-None-Match: W/{tag}\r\n"), 304, "").await;
    let partial = request(
        addr,
        get,
        &format!("Range: bytes=1-3\r\nIf-Range: {tag}\r\n"),
        206,
        "123",
    )
    .await;
    assert!(partial.contains("content-range: bytes 1-3/10"));
    assert!(partial.contains("content-length: 3"));
    request(addr, get, "Range: bytes=-2\r\n", 206, "89").await;
    request(addr, get, "Range: bytes=7-\r\n", 206, "789").await;
    request(addr, get, "Range: bytes=8-999\r\n", 206, "89").await;
    request(
        addr,
        get,
        "Range: bytes=5-\r\nIf-Range: \"old\"\r\n",
        200,
        "0123456789",
    )
    .await;
    for range in ["10-", "4-3", "0-1,4-5", "-0", "bad"] {
        let head = request(addr, get, &format!("Range: bytes={range}\r\n"), 416, "").await;
        assert!(head.contains("content-range: bytes */10"));
    }
    request(addr, "GET /empty.zip", "Range: bytes=0-\r\n", 416, "").await;
}

#[tokio::test]
async fn disallows_writes_hidden_files_and_escapes() {
    let (_dir, addr) = host().await;
    for method in ["PUT", "POST", "DELETE", "PATCH"] {
        let head = request(addr, &format!("{method} /releases.dc"), "", 405, "").await;
        assert!(head.contains("allow: GET, HEAD"));
    }
    for path in [
        "/.private/file",
        "/%2Eprivate/file",
        "/../outside",
        "/%2e%2e/outside",
        "/pack%2f..%2f..%2foutside",
        "/..%5coutside",
        "/releases.dc%00",
        "/releases.dc::$DATA",
    ] {
        request(addr, &format!("GET {path}"), "", 404, "").await;
    }
    request(addr, "GET /releases.dc", "", 200, "root").await;
}

#[cfg(unix)]
#[tokio::test]
async fn refuses_symlinks_in_any_component() {
    use std::os::unix::fs::symlink;
    let (dir, addr) = host().await;
    let root = dir.path().join("public");
    symlink("../outside", root.join("file")).unwrap();
    symlink("..", root.join("parent")).unwrap();
    request(addr, "GET /file", "", 404, "").await;
    request(addr, "GET /parent/outside", "", 404, "").await;
}
