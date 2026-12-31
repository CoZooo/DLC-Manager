fn main() {
    println!("cargo::rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android") {
        // 对齐加载段，但保留旧设备链接器要求的 4 KiB RELRO 边界。
        println!("cargo::rustc-link-arg=-Wl,-z,max-page-size=16384");
    }
}
