use cap_std::{ambient_authority, fs::Dir};
use hyper::{server::conn::http1, service::service_fn};
use hyper_util::rt::{TokioIo, TokioTimer};
use std::{env, io, net::SocketAddr, path::PathBuf, sync::Arc, time::Duration};
use tokio::{net::TcpListener, sync::Semaphore};
use tokio_io_timeout::TimeoutStream;

mod files;
#[cfg(test)]
mod tests;

const USAGE: &str = "Usage: dlc-update-host --root DIR [--bind 127.0.0.1:18081]";
const MAX_CONNECTIONS: usize = 32;

#[tokio::main(flavor = "current_thread")]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut root = None;
    let mut bind: SocketAddr = "127.0.0.1:18081".parse()?;
    let mut args = env::args_os().skip(1);
    while let Some(arg) = args.next() {
        match arg.to_str() {
            Some("--root") => root = Some(PathBuf::from(args.next().ok_or(USAGE)?)),
            Some("--bind") => bind = args.next().ok_or(USAGE)?.to_str().ok_or(USAGE)?.parse()?,
            Some("--help" | "-h") => {
                println!("{USAGE}");
                return Ok(());
            }
            _ => return Err(USAGE.into()),
        }
    }
    let root = Arc::new(Dir::open_ambient_dir(
        root.ok_or(USAGE)?,
        ambient_authority(),
    )?);
    let listener = TcpListener::bind(bind).await?;
    eprintln!("Listening on http://{}", listener.local_addr()?);
    serve(listener, root).await?;
    Ok(())
}

async fn serve(listener: TcpListener, root: Arc<Dir>) -> io::Result<()> {
    let slots = Arc::new(Semaphore::new(MAX_CONNECTIONS));
    loop {
        let permit = slots.clone().acquire_owned().await.unwrap();
        let (socket, _) = match listener.accept().await {
            Ok(connection) => connection,
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::ConnectionAborted
                        | io::ErrorKind::ConnectionReset
                        | io::ErrorKind::Interrupted
                ) =>
            {
                continue;
            }
            Err(error) => return Err(error),
        };
        let root = root.clone();
        tokio::spawn(async move {
            let _permit = permit;
            let mut stream = TimeoutStream::new(socket);
            stream.set_read_timeout(Some(Duration::from_secs(30)));
            stream.set_write_timeout(Some(Duration::from_secs(60)));
            let _ = http1::Builder::new()
                .timer(TokioTimer::new())
                // 长时间下载时客户端不必持续发送数据。
                .half_close(true)
                .header_read_timeout(Duration::from_secs(10))
                .max_buf_size(32 * 1024)
                .serve_connection(
                    TokioIo::new(Box::pin(stream)),
                    service_fn(move |req| files::respond(root.clone(), req)),
                )
                .await;
        });
    }
}
