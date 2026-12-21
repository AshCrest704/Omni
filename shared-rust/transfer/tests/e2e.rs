//! 端到端集成测试：真实 TLS 握手 + 双向身份核验 + 文件传输。
//!
//! 这些测试会真的监听 127.0.0.1 的随机端口并跑完整会话，
//! 覆盖单元测试覆盖不到的部分：rustls 握手、双向证书、分块流。

use std::path::PathBuf;
use std::time::Duration;

use omni_transfer::identity::Identity;
use omni_transfer::server::{accept_one, listen, send_one, Decision, OfferInfo, ReceiveConfig};
use omni_transfer::PROTOCOL_VERSION;

/// 建一个临时目录。
fn temp_dir(tag: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "omni-it-{tag}-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    ));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn write_file(path: &std::path::Path, len: usize, seed: u8) -> Vec<u8> {
    let data: Vec<u8> = (0..len).map(|i| ((i as u64 + seed as u64) % 251) as u8).collect();
    std::fs::write(path, &data).unwrap();
    data
}

#[tokio::test]
async fn transfer_with_mutual_tls_succeeds() {
    let dir = temp_dir("mtls");
    let src = dir.join("payload.bin");
    let data = write_file(&src, 300_000, 17);
    let sha = omni_transfer::transfer::sha256_file(&src).await.unwrap();

    let receiver_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();

    let (listener, addr) = listen("127.0.0.1:0", &receiver_id).await.unwrap();
    let dest = dir.join("dest");

    // 接收端信任发送端指纹 → 双向钉扎
    let config = ReceiveConfig {
        dest_dir: dest.clone(),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|o: &OfferInfo| {
            // 回调拿到的必须是 TLS 层证明过的指纹
            assert_eq!(o.peer_fingerprint.len(), 64);
            Some(Decision::Accept { offset: 0 })
        }),
    };

    let receiver_fp = receiver_id.fingerprint().to_string();
    let recv = tokio::spawn(async move { accept_one(&listener, &receiver_id, &config).await });

    let res = send_one(&addr.to_string(), &receiver_fp, &sender_id, "sender", &src).await;
    assert!(res.is_ok(), "发送应成功：{res:?}");

    let got = recv.await.unwrap().expect("接收应成功");
    assert_eq!(got.size, data.len() as u64);
    assert_eq!(got.sha256, sha);
    assert_eq!(std::fs::read(&got.path).unwrap(), data);
    assert!(
        !omni_transfer::transfer::part_path(&got.path).exists(),
        "不应残留 .part"
    );

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn server_rejects_untrusted_client_certificate() {
    let dir = temp_dir("untrusted");
    let src = dir.join("p.bin");
    write_file(&src, 1024, 3);

    let receiver_id = Identity::generate().unwrap();
    let stranger = Identity::generate().unwrap();

    let (listener, addr) = listen("127.0.0.1:0", &receiver_id).await.unwrap();
    let config = ReceiveConfig {
        dest_dir: dir.join("dest"),
        device_name: "receiver".into(),
        // 只信任一个**别的**指纹：陌生客户端必须被拒
        trusted_client_fingerprints: vec!["b".repeat(64)],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };

    let receiver_fp = receiver_id.fingerprint().to_string();
    let recv = tokio::spawn(async move { accept_one(&listener, &receiver_id, &config).await });
    let res = send_one(&addr.to_string(), &receiver_fp, &stranger, "x", &src).await;
    assert!(res.is_err(), "不受信任的客户端必须握手失败");

    let got = recv.await.unwrap();
    assert!(got.is_err(), "服务端不应完成会话");
    assert!(!dir.join("dest").exists() || std::fs::read_dir(dir.join("dest")).unwrap().count() == 0);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn client_rejects_wrong_server_fingerprint() {
    let dir = temp_dir("wrongfp");
    let src = dir.join("p.bin");
    write_file(&src, 512, 9);

    let receiver_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &receiver_id).await.unwrap();
    let config = ReceiveConfig {
        dest_dir: dir.join("dest"),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let receiver_fp = receiver_id.fingerprint().to_string();
    let recv = tokio::spawn(async move { accept_one(&listener, &receiver_id, &config).await });

    let wrong = "0".repeat(64);
    let res = send_one(&addr.to_string(), &wrong, &sender_id, "x", &src).await;
    assert!(res.is_err(), "服务端指纹不匹配时必须失败");
    let _ = recv.await;

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn refuse_overwrite_by_default() {
    let dir = temp_dir("overwrite");
    let src = dir.join("dup.bin");
    let data = write_file(&src, 4096, 5);
    let dest = dir.join("dest");
    std::fs::create_dir_all(&dest).unwrap();
    // 目标已存在同名文件
    std::fs::write(dest.join("dup.bin"), b"old").unwrap();

    let receiver_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &receiver_id).await.unwrap();
    let config = ReceiveConfig {
        dest_dir: dest.clone(),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let receiver_fp = receiver_id.fingerprint().to_string();
    let recv = tokio::spawn(async move { accept_one(&listener, &receiver_id, &config).await });

    let res = send_one(&addr.to_string(), &receiver_fp, &sender_id, "s", &src).await;
    assert!(res.is_err(), "默认不覆盖：应被拒绝");
    let _ = recv.await;

    // 原文件必须原样保留
    assert_eq!(std::fs::read(dest.join("dup.bin")).unwrap(), b"old");
    let _ = data;
    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn pairing_payload_roundtrip() {
    use omni_transfer::pairing::PairPayload;
    let id = Identity::generate().unwrap();
    let p = PairPayload::new("192.168.1.9", 47811, id.fingerprint(), "客厅电脑");
    let text = p.encode();
    let back = PairPayload::decode(&text).unwrap();
    assert_eq!(back, p);
    assert_eq!(back.fingerprint, id.fingerprint());
}

#[tokio::test]
async fn hello_version_is_current() {
    // 防止有人发版忘了升协议版本而两端静默不兼容
    assert_eq!(PROTOCOL_VERSION, 1);
    // 握手超时不应挂死：给测试一个上界（此处仅确认常量可访问）
    let _ = Duration::from_secs(1);
}

#[tokio::test]
async fn multi_file_session_transfers_all() {
    use omni_transfer::server::{accept_session, send_many};

    let dir = temp_dir("multi");
    let receiver_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &receiver_id).await.unwrap();
    let dest = dir.join("dest");
    let receiver_fp = receiver_id.fingerprint().to_string();

    // 三个不同大小的文件
    let mut files = Vec::new();
    let mut expected = Vec::new();
    for (i, len) in [1024usize, 65_536, 200_000].into_iter().enumerate() {
        let p = dir.join(format!("f{i}.bin"));
        let data = write_file(&p, len, i as u8);
        expected.push((p.clone(), data));
        files.push(p);
    }

    let config = ReceiveConfig {
        dest_dir: dest.clone(),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let recv = tokio::spawn(async move {
        let (stream, _) = __accept_with(listener).await;
        accept_session(stream, &receiver_id, &config).await
    });

    let sent = send_many(&addr.to_string(), &receiver_fp, &sender_id, "sender", &files)
        .await
        .unwrap();
    assert_eq!(sent, 3, "三个文件都应成功发送");

    let got = recv.await.unwrap().expect("会话应成功");
    assert_eq!(got.len(), 3, "三个文件都应落盘");
    for (path, data) in expected {
        let name = path.file_name().unwrap().to_string_lossy().into_owned();
        let saved = dest.join(&name);
        assert_eq!(std::fs::read(&saved).unwrap(), data, "内容必须一致：{name}");
    }

    let _ = std::fs::remove_dir_all(&dir);
}

/// 辅助：从 listener accept 一个连接。
async fn __accept_with(listener: tokio::net::TcpListener) -> (tokio::net::TcpStream, std::net::SocketAddr) {
    listener.accept().await.unwrap()
}

#[tokio::test]
async fn group_send_to_two_receivers_concurrently() {
    use omni_transfer::server::{accept_session, send_group, GroupTarget};

    let dir = temp_dir("group");
    let sender_identity = Identity::generate().unwrap();

    // 两个独立接收端，各自一条监听
    let mut receivers = Vec::new();
    let mut targets = Vec::new();
    for i in 0..2u8 {
        let recv_id = Identity::generate().unwrap();
        let (listener, addr) = listen("127.0.0.1:0", &recv_id).await.unwrap();
        let dest = dir.join(format!("dest{i}"));
        let config = ReceiveConfig {
            dest_dir: dest.clone(),
            device_name: format!("recv{i}"),
            // 群发时发送端为每个目标生成一次性会话身份，这里用配对模式
            trusted_client_fingerprints: Vec::new(),
            allow_overwrite: false,
            confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
        };
        let recv_fp = recv_id.fingerprint().to_string();
        let handle = tokio::spawn(async move {
            let (stream, _) = listener.accept().await.unwrap();
            accept_session(stream, &recv_id, &config).await
        });
        receivers.push((dest, handle));
        targets.push(GroupTarget {
            addr: addr.to_string(),
            fingerprint: recv_fp,
        });
    }

    let files = {
        let mut v = Vec::new();
        for i in 0..2u8 {
            let p = dir.join(format!("g{i}.bin"));
            write_file(&p, 20_000 + i as usize * 1000, i);
            v.push(p);
        }
        v
    };

    let results = send_group(&targets, &sender_identity, "sender", &files).await;
    assert_eq!(results.len(), 2);
    assert!(results.iter().all(|r| r.status == "done"), "两个目标都应成功：{results:?}");
    assert!(results.iter().all(|r| r.sent_files == 2));

    // 两端都应收到两个文件
    for (dest, handle) in receivers {
        let got = handle.await.unwrap().expect("接收会话应成功");
        assert_eq!(got.len(), 2, "每个目标都应收到 2 个文件");
        for (i, _) in files.iter().enumerate() {
            assert!(dest.join(format!("g{i}.bin")).exists(), "文件应落盘：g{i}.bin");
        }
    }

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn directory_sync_preserves_nested_paths() {
    use omni_transfer::server::{accept_session, send_sync};
    use omni_transfer::sync;

    let dir = temp_dir("sync");
    let src_root = dir.join("src");
    // 造一份带子目录的源目录
    std::fs::create_dir_all(src_root.join("sub/deep")).unwrap();
    std::fs::write(src_root.join("a.txt"), b"aaa").unwrap();
    std::fs::write(src_root.join("sub/b.txt"), b"bbb").unwrap();
    std::fs::write(src_root.join("sub/deep/c.bin"), vec![7u8; 5000]).unwrap();

    let local = sync::scan(&src_root, 100, 8).await.unwrap();
    assert_eq!(local.entries.len(), 3, "应扫出 3 个文件");
    // 相对路径必须是 / 分隔且带子目录
    let paths: Vec<&str> = local.entries.iter().map(|e| e.relative_path.as_str()).collect();
    assert!(paths.contains(&"a.txt"), "{paths:?}");
    assert!(paths.contains(&"sub/b.txt"), "{paths:?}");
    assert!(paths.contains(&"sub/deep/c.bin"), "{paths:?}");

    // 对端为空目录 → 全部是 Added
    let remote = sync::Manifest::default();
    let changes = sync::diff(&local, &remote);
    assert_eq!(changes.len(), 3);
    assert!(changes.iter().all(|c| c.kind() == "added"));

    let recv_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &recv_id).await.unwrap();
    let dest = dir.join("dest");
    let config = ReceiveConfig {
        dest_dir: dest.clone(),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let receiver_fp = recv_id.fingerprint().to_string();
    let recv = tokio::spawn(async move {
        let (stream, _) = listener.accept().await.unwrap();
        accept_session(stream, &recv_id, &config).await
    });

    let sent_res = send_sync(&addr.to_string(), &receiver_fp, &sender_id, "sender", &src_root, &changes).await;
    if sent_res.is_err() {
        let recv_res = recv.await.unwrap();
        panic!("send_sync failed: {sent_res:?}; receiver: {recv_res:?}");
    }
    assert_eq!(sent_res.unwrap(), 3);

    let got = recv.await.unwrap().expect("同步会话应成功");
    assert_eq!(got.len(), 3);

    // 目录层级必须被保留
    assert_eq!(std::fs::read(dest.join("a.txt")).unwrap(), b"aaa");
    assert_eq!(std::fs::read(dest.join("sub/b.txt")).unwrap(), b"bbb");
    assert_eq!(std::fs::read(dest.join("sub/deep/c.bin")).unwrap().len(), 5000);

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn directory_sync_rejects_traversal_path() {
    use omni_transfer::server::{accept_session, send_sync};
    use omni_transfer::sync;

    let dir = temp_dir("sync-evil");
    let src_root = dir.join("src");
    std::fs::create_dir_all(&src_root).unwrap();
    std::fs::write(src_root.join("ok.txt"), b"x").unwrap();

    // 伪造一条带 `..` 的变更（模拟恶意对端）
    let evil = sync::ManifestEntry {
        relative_path: "../escape.txt".to_string(),
        size: 1,
        sha256: "0".repeat(64),
        mtime_ms: 0,
    };
    let changes = vec![sync::Change::Added(evil)];

    let recv_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &recv_id).await.unwrap();
    let dest = dir.join("dest");
    let config = ReceiveConfig {
        dest_dir: dest.clone(),
        device_name: "receiver".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let receiver_fp = recv_id.fingerprint().to_string();
    let recv = tokio::spawn(async move {
        let (stream, _) = listener.accept().await.unwrap();
        accept_session(stream, &recv_id, &config).await
    });

    // 发送端在 safe_join 阶段就应拒绝，不会真的发出去
    let res = send_sync(&addr.to_string(), &receiver_fp, &sender_id, "s", &src_root, &changes).await;
    assert!(res.is_err(), "带 .. 的路径必须被拒绝");
    let _ = recv.await;
    // 逃生文件绝不能出现在上级目录
    assert!(!dir.join("escape.txt").exists());
    assert!(!dir.parent().unwrap().join("escape.txt").exists());

    let _ = std::fs::remove_dir_all(&dir);
}

#[tokio::test]
async fn sync_preview_fetches_remote_manifest_and_diffs() {
    use omni_transfer::server::{accept_session, fetch_manifest};
    use omni_transfer::sync;

    let dir = temp_dir("sync-preview");

    // 本地源目录：a 新增、b 内容不同、d 本地没有
    let src_root = dir.join("src");
    std::fs::create_dir_all(&src_root).unwrap();
    std::fs::write(src_root.join("a.txt"), b"new-a").unwrap();
    std::fs::write(src_root.join("b.txt"), b"local-b").unwrap();

    // 对端目录：b 是旧内容、d 只在对端存在
    let remote_root = dir.join("remote");
    std::fs::create_dir_all(&remote_root).unwrap();
    std::fs::write(remote_root.join("b.txt"), b"remote-b").unwrap();
    std::fs::write(remote_root.join("d.txt"), b"only-remote").unwrap();

    let remote_id = Identity::generate().unwrap();
    let sender_id = Identity::generate().unwrap();
    let (listener, addr) = listen("127.0.0.1:0", &remote_id).await.unwrap();
    let config = ReceiveConfig {
        dest_dir: remote_root.clone(),
        device_name: "remote".into(),
        trusted_client_fingerprints: vec![sender_id.fingerprint().to_string()],
        allow_overwrite: false,
        confirm: Box::new(|_: &OfferInfo| Some(Decision::Accept { offset: 0 })),
    };
    let remote_fp = remote_id.fingerprint().to_string();
    let handle = tokio::spawn(async move {
        let (stream, _) = listener.accept().await.unwrap();
        accept_session(stream, &remote_id, &config).await
    });

    let remote_manifest = fetch_manifest(&addr.to_string(), &remote_fp, &sender_id, "sender")
        .await
        .unwrap();
    assert_eq!(remote_manifest.entries.len(), 2, "对端应有 2 个文件");

    let local_manifest = sync::scan(&src_root, 100, 8).await.unwrap();
    let changes = sync::diff(&local_manifest, &remote_manifest);

    let kinds: Vec<(&str, &str)> = changes.iter().map(|c| (c.kind(), c.path())).collect();
    assert!(kinds.contains(&("added", "a.txt")), "{kinds:?}");
    assert!(kinds.contains(&("modified", "b.txt")), "{kinds:?}");
    assert!(kinds.contains(&("deleted", "d.txt")), "{kinds:?}");

    let _ = handle.await;
    let _ = std::fs::remove_dir_all(&dir);
}
