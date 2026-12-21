//! 最小 CLI：Windows 端与 Android 端联调用的传输工具。
//!
//! 用法：
//! ```text
//! omni-transfer-cli identity                 # 生成并打印身份指纹（不打印私钥）
//! omni-transfer-cli receive <bind-addr> <dest-dir> [--overwrite]
//! omni-transfer-cli send <addr> <server-fingerprint> <file>
//! ```
//!
//! 这是**测试/联调入口**，不是最终 Windows 桌面 UI；Windows 桌面工程后续阶段
//! 会复用同一个 `omni_transfer` crate。

use std::path::PathBuf;

use omni_transfer::identity::Identity;
use omni_transfer::server::{accept_one, listen, send_one, Decision, OfferInfo, ReceiveConfig};

#[tokio::main]
async fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.is_empty() {
        eprintln!("用法：omni-transfer-cli <identity|receive|send> ...");
        std::process::exit(2);
    }
    let result: Result<(), String> = match args[0].as_str() {
        "identity" => {
            match Identity::generate() {
                Ok(id) => {
                    println!("fingerprint={}", id.fingerprint());
                    println!("cert_pem_len={}", id.cert_pem.len());
                    println!("key_pem_len={}", id.key_pem.len());
                    Ok(())
                }
                Err(e) => Err(e.to_string()),
            }
        }
        "receive" => {
            if args.len() < 3 {
                Err("receive 需要 <bind-addr> <dest-dir>".into())
            } else {
                run_receive(&args[1], &args[2], args.iter().any(|a| a == "--overwrite")).await
            }
        }
        "send" => {
            if args.len() < 4 {
                Err("send 需要 <addr> <server-fingerprint> <file>".into())
            } else {
                run_send(&args[1], &args[2], &args[3]).await
            }
        }
        other => Err(format!("未知子命令：{other}")),
    };
    if let Err(e) = result {
        eprintln!("错误：{e}");
        std::process::exit(1);
    }
}

async fn run_receive(bind: &str, dest: &str, overwrite: bool) -> Result<(), String> {
    let id = Identity::generate().map_err(|e| e.to_string())?;
    println!("fingerprint={}", id.fingerprint());
    let (listener, addr) = listen(bind, &id).await.map_err(|e| e.to_string())?;
    println!("listening={addr}");
    let dest_dir = PathBuf::from(dest);
    let config = ReceiveConfig {
        dest_dir,
        device_name: "cli-receiver".to_string(),
        // 联调工具：配对模式（接受任意客户端证书，仅用于本机测试）
        trusted_client_fingerprints: Vec::new(),
        allow_overwrite: overwrite,
        confirm: Box::new(|offer: &OfferInfo| {
            println!(
                "offer from {} ({}): {} ({} bytes)",
                offer.device_name, offer.device_id, offer.file_name, offer.size
            );
            Some(Decision::Accept { offset: 0 })
        }),
    };
    let got = accept_one(&listener, &id, &config).await.map_err(|e| e.to_string())?;
    println!("received={} size={} sha256={}", got.path.display(), got.size, got.sha256);
    Ok(())
}

async fn run_send(addr: &str, fp: &str, file: &str) -> Result<(), String> {
    let id = Identity::generate().map_err(|e| e.to_string())?;
    let path = PathBuf::from(file);
    send_one(addr, fp, &id, "cli-sender", &path).await.map_err(|e| e.to_string())?;
    println!("sent={file}");
    Ok(())
}
