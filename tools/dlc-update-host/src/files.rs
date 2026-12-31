use cap_fs_ext::{DirExt, FollowSymlinks, MetadataExt, OpenOptionsFollowExt};
use cap_std::fs::{Dir, OpenOptions};
use futures_util::StreamExt;
use http_body_util::{BodyExt, Full, StreamBody, combinators::UnsyncBoxBody};
use hyper::{
    Method, Request, Response, StatusCode,
    body::{Bytes, Frame, Incoming},
    header::*,
};
use percent_encoding::percent_decode_str;
use std::{fs::File, io, path::Path, sync::Arc, time::UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio_util::io::ReaderStream;

type Body = UnsyncBoxBody<Bytes, io::Error>;
#[cfg(windows)]
const HIDDEN_OR_REPARSE_POINT: u32 = 0x2 | 0x400;

fn body(text: &'static str) -> Body {
    Full::new(Bytes::from_static(text.as_bytes()))
        .map_err(|never| match never {})
        .boxed_unsync()
}

pub async fn respond(root: Arc<Dir>, req: Request<Incoming>) -> io::Result<Response<Body>> {
    let (req, _) = req.into_parts();
    let response = Response::builder().header(X_CONTENT_TYPE_OPTIONS, "nosniff");
    if !matches!(req.method, Method::GET | Method::HEAD) {
        return Ok(response
            .status(StatusCode::METHOD_NOT_ALLOWED)
            .header(ALLOW, "GET, HEAD")
            .body(body(""))
            .unwrap());
    }
    let head = req.method == Method::HEAD;
    if req.uri.path() == "/health" {
        return Ok(response
            .header(CONTENT_TYPE, "text/plain; charset=utf-8")
            .header(CONTENT_LENGTH, 3)
            .header(CACHE_CONTROL, "no-store")
            .body(body(if head { "" } else { "ok\n" }))
            .unwrap());
    }

    let uri = req.uri;
    let Some(asset) = tokio::task::spawn_blocking(move || open(&root, uri.path())).await? else {
        return Ok(response
            .status(StatusCode::NOT_FOUND)
            .body(body(""))
            .unwrap());
    };

    let Asset {
        file,
        mime,
        size,
        etag,
    } = asset;
    let response = response
        .header(CONTENT_TYPE, mime)
        .header(CACHE_CONTROL, "no-cache")
        .header(ETAG, &etag)
        .header(ACCEPT_RANGES, "bytes");
    let unchanged = req
        .headers
        .get_all(IF_NONE_MATCH)
        .iter()
        .filter_map(|header| header.to_str().ok())
        .flat_map(|value| value.split(','))
        .map(str::trim)
        .any(|tag| tag == "*" || tag.strip_prefix("W/").unwrap_or(tag) == etag);
    if unchanged {
        return Ok(response
            .status(StatusCode::NOT_MODIFIED)
            .body(body(""))
            .unwrap());
    }

    let (response, start, len) = match requested_range(&req.headers, &etag, size) {
        Ok(Some((start, end))) => (
            response
                .status(StatusCode::PARTIAL_CONTENT)
                .header(CONTENT_RANGE, format!("bytes {start}-{end}/{size}")),
            start,
            end - start + 1,
        ),
        Ok(None) => (response, 0, size),
        Err(()) => {
            return Ok(response
                .status(StatusCode::RANGE_NOT_SATISFIABLE)
                .header(CONTENT_RANGE, format!("bytes */{size}"))
                .header(CONTENT_LENGTH, 0)
                .body(body(""))
                .unwrap());
        }
    };
    let content = if head || len == 0 {
        body("")
    } else {
        let mut file = tokio::fs::File::from_std(file);
        if start != 0 {
            file.seek(io::SeekFrom::Start(start)).await?;
        }
        let stream = ReaderStream::with_capacity(file.take(len), 64 * 1024)
            .map(|chunk| chunk.map(Frame::data));
        StreamBody::new(stream).boxed_unsync()
    };
    Ok(response.header(CONTENT_LENGTH, len).body(content).unwrap())
}

fn requested_range(headers: &HeaderMap, etag: &str, size: u64) -> Result<Option<(u64, u64)>, ()> {
    let mut values = headers.get_all(RANGE).iter();
    let Some(range) = values.next() else {
        return Ok(None);
    };
    if headers.get(IF_RANGE).is_some_and(|tag| tag != etag) {
        return Ok(None);
    }
    let value = range.to_str().map_err(|_| ())?;
    if size == 0 || values.next().is_some() || value.contains(',') {
        return Err(());
    }
    let ranges = http_range_header::parse_range_header(value)
        .and_then(|ranges| ranges.validate(size))
        .map_err(|_| ())?;
    let range = ranges.first().ok_or(())?;
    Ok(Some((*range.start(), *range.end())))
}

struct Asset {
    file: File,
    mime: &'static str,
    size: u64,
    etag: String,
}

fn open(root: &Dir, path: &str) -> Option<Asset> {
    let mut dir = root.try_clone().ok()?;
    let mut parts = path.strip_prefix('/')?.split('/').peekable();
    // 逐级打开目录句柄，避免校验路径后再打开时跟随被替换的链接。
    while let Some(part) = parts.next() {
        let last = parts.peek().is_none();
        let part = if last && part.is_empty() {
            "releases.dc"
        } else {
            part
        };
        let name = percent_decode_str(part).decode_utf8().ok()?;
        if name.is_empty()
            || name.starts_with('.')
            || name.contains(['/', '\\', ':'])
            || name.chars().any(char::is_control)
        {
            return None;
        }
        let name = name.as_ref();
        let meta = dir.symlink_metadata(name).ok()?;
        #[cfg(windows)]
        if cap_fs_ext::OsMetadataExt::file_attributes(&meta) & HIDDEN_OR_REPARSE_POINT != 0 {
            return None;
        }
        if !last {
            dir = dir.open_dir_nofollow(name).ok()?;
            continue;
        }
        if !meta.is_file() {
            return None;
        }
        let mut options = OpenOptions::new();
        options.read(true).follow(FollowSymlinks::No);
        let file = dir.open_with(name, &options).ok()?;
        let metadata = file.metadata().ok()?;
        let size = metadata.len();
        let modified = metadata
            .modified()
            .ok()?
            .into_std()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default();
        let etag = format!(
            "\"{:x}-{:x}-{size:x}\"",
            metadata.ino(),
            modified.as_nanos()
        );
        return Some(Asset {
            file: file.into_std(),
            mime: content_type(name),
            size,
            etag,
        });
    }
    None
}

fn content_type(name: &str) -> &'static str {
    let extension = Path::new(name).extension().and_then(|ext| ext.to_str());
    match extension.unwrap_or_default().to_ascii_lowercase().as_str() {
        "dc" | "txt" | "md" | "properties" => "text/plain; charset=utf-8",
        "zip" => "application/zip",
        "jar" => "application/java-archive",
        "mrpack" => "application/x-modrinth-modpack+zip",
        "json" => "application/json",
        _ => "application/octet-stream",
    }
}
