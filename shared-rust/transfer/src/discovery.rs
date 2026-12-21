//! 局域网发现（mDNS / DNS-SD）。
//!
//! ## 服务定义
//!
//! - 服务类型：`_omni-transfer._tcp.local.`
//! - TXT 记录：`v`（协议版本）、`fp`（证书指纹）、`n`（设备名，UTF-8 百分号编码）
//! - SRV：实例名 + 端口；A/AAAA：地址
//!
//! ## 身份边界（文档 18.8）
//!
//! mDNS **只用于发现**，绝不作为身份依据：TXT 里的 `fp` 只是「它声称自己是谁」，
//! 真正建连时必须用 TLS 握手拿到的证书指纹做钉扎比对。攻击者可以广播任意
//! 指纹，但无法通过 TLS 握手的证书校验。

use std::collections::HashMap;
use std::time::Duration;

use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};

use crate::{Result, TransferError, PROTOCOL_VERSION};

/// 服务类型（带 `.local.` 后缀）。
pub const SERVICE_TYPE: &str = "_omni-transfer._tcp.local.";

/// 一条发现结果。
#[derive(Debug, Clone, PartialEq)]
pub struct DiscoveredPeer {
    /// 实例全名（mDNS 唯一标识）。
    pub instance: String,
    /// 主机名（如 `my-pc.local.`）。
    pub host: String,
    /// 地址（优先 IPv4）。
    pub address: String,
    /// 端口。
    pub port: u16,
    /// 对方声称的指纹（**不可信**，仅用于 UI 预填；连接时必须重新核验）。
    pub claimed_fingerprint: String,
    /// 对方显示名。
    pub device_name: String,
}

/// 广播本机服务；返回的 handle 需要保活（drop 即注销）。
pub struct Announcer {
    daemon: ServiceDaemon,
    fullname: String,
}

impl Announcer {
    /// 注册本机服务。
    ///
    /// @param instance 实例名（建议用设备名或指纹前 8 位，避免重名）
    pub fn start(
        instance: &str,
        host_ipv4: &str,
        port: u16,
        fingerprint: &str,
        device_name: &str,
    ) -> Result<Self> {
        let daemon = ServiceDaemon::new()
            .map_err(|e| TransferError::Protocol(format!("启动 mDNS 失败：{e}")))?;
        let host_name = format!("{}.local.", sanitize_label(instance));

        let mut props: HashMap<String, String> = HashMap::new();
        props.insert("v".to_string(), PROTOCOL_VERSION.to_string());
        props.insert("fp".to_string(), fingerprint.to_ascii_lowercase());
        props.insert("n".to_string(), percent_encode(device_name));

        let info = ServiceInfo::new(
            SERVICE_TYPE,
            &sanitize_label(instance),
            &host_name,
            host_ipv4,
            port,
            props,
        )
        .map_err(|e| TransferError::Protocol(format!("构造 mDNS 服务信息失败：{e}")))?
        .enable_addr_auto();

        let fullname = info.get_fullname().to_string();
        daemon
            .register(info)
            .map_err(|e| TransferError::Protocol(format!("注册 mDNS 服务失败：{e}")))?;
        Ok(Self { daemon, fullname })
    }

    /// 取消广播。
    pub fn stop(self) {
        let _ = self.daemon.unregister(&self.fullname);
        let _ = self.daemon.shutdown();
    }
}

/// 发现器：持有 daemon 与接收端。
pub struct Discovery {
    daemon: ServiceDaemon,
    receiver: mdns_sd::Receiver<ServiceEvent>,
}

impl Discovery {
    /// 开始浏览局域网内的 Omni 传输服务。
    pub fn start() -> Result<Self> {
        let daemon = ServiceDaemon::new()
            .map_err(|e| TransferError::Protocol(format!("启动 mDNS 失败：{e}")))?;
        let receiver = daemon
            .browse(SERVICE_TYPE)
            .map_err(|e| TransferError::Protocol(format!("浏览 mDNS 服务失败：{e}")))?;
        Ok(Self { daemon, receiver })
    }

    /// 阻塞收集一段时间内的发现结果（去重后返回）。
    ///
    /// 为什么用「限时收集」而不是常驻回调：JNI 侧是同步调用模型，
    /// 每轮收集 1.5 秒后返回当前列表，UI 侧自己定刷新节奏，避免跨线程回调表。
    pub fn collect(&self, window: Duration) -> Vec<DiscoveredPeer> {
        let deadline = std::time::Instant::now() + window;
        let mut found: HashMap<String, DiscoveredPeer> = HashMap::new();
        loop {
            let now = std::time::Instant::now();
            if now >= deadline {
                break;
            }
            match self.receiver.recv_timeout(deadline - now) {
                Ok(ServiceEvent::ServiceResolved(info)) => {
                    let peer = peer_from_info(&info);
                    if let Some(peer) = peer {
                        found.insert(peer.instance.clone(), peer);
                    }
                }
                Ok(_) => {}
                Err(_) => break,
            }
        }
        let mut out: Vec<DiscoveredPeer> = found.into_values().collect();
        out.sort_by(|a, b| a.device_name.cmp(&b.device_name));
        out
    }

    /// 停止浏览。
    pub fn stop(self) {
        let _ = self.daemon.stop_browse(SERVICE_TYPE);
        let _ = self.daemon.shutdown();
    }
}

fn peer_from_info(info: &mdns_sd::ResolvedService) -> Option<DiscoveredPeer> {
    let fingerprint = info
        .get_property_val_str("fp")
        .map(|s| s.to_ascii_lowercase())
        .filter(|s| s.len() == 64)
        // 没有合法指纹的广播不进入候选列表：无法核验身份，连了也没用
        .unwrap_or_default();
    if fingerprint.is_empty() {
        return None;
    }
    // 优先 IPv4：局域网里 IPv6 链路本地地址常需 scope id，跨端输入体验差。
    // 一个 IPv4 都没有时退回任意地址（可能是 IPv6-only 网络）。
    let address = info
        .get_addresses_v4()
        .into_iter()
        .next()
        .map(|a| a.to_string())
        .or_else(|| info.get_addresses().iter().next().map(|a| a.to_string()))?;
    Some(DiscoveredPeer {
        instance: info.get_fullname().to_string(),
        host: info.get_hostname().to_string(),
        address,
        port: info.get_port(),
        claimed_fingerprint: fingerprint,
        device_name: percent_decode(info.get_property_val_str("n").unwrap_or("")),
    })
}

fn sanitize_label(s: &str) -> String {
    let cleaned: String = s
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '-' { c } else { '-' })
        .collect();
    if cleaned.is_empty() {
        "omni".to_string()
    } else {
        cleaned
    }
}

fn percent_encode(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for b in s.as_bytes() {
        let c = *b as char;
        if c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.' | '~') {
            out.push(c);
        } else {
            out.push('%');
            out.push_str(&format!("{b:02X}"));
        }
    }
    out
}

fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(v) = u8::from_str_radix(hex, 16) {
                    out.push(v);
                    i += 3;
                    continue;
                }
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitize_label_strips_non_ascii() {
        assert_eq!(sanitize_label("我的电脑"), "----");
        assert_eq!(sanitize_label("omni-pc"), "omni-pc");
        assert_eq!(sanitize_label(""), "omni");
    }

    #[test]
    fn percent_roundtrip() {
        let s = "我的电脑 A";
        assert_eq!(percent_decode(&percent_encode(s)), s);
    }
}
