import os from "node:os";

export interface LanInterfaceCandidate {
  name: string;
  address: string;
  netmask: string;
  broadcastAddress: string;
  score: number;
}

const VIRTUAL_INTERFACE_PATTERNS = [
  /loopback/i,
  /\bvethernet\b/i,
  /\bwsl\b/i,
  /hyper-?v/i,
  /vmware/i,
  /vmnet/i,
  /virtualbox/i,
  /vbox/i,
  /docker/i,
  /tailscale/i,
  /zerotier/i,
  /wireguard/i,
  /\bwg\d*\b/i,
  /\btun\d*\b/i,
  /\btap\d*\b/i,
  /clash/i,
  /mihomo/i,
  /sing-?box/i,
  /utun/i,
  /meta/i,
  /nordlynx/i,
  /hamachi/i,
  /teredo/i,
  /bluetooth/i,
];

const PREFERRED_INTERFACE_PATTERNS = [
  /wi-?fi/i,
  /wlan/i,
  /wireless/i,
  /以太网/i,
  /ethernet/i,
  /^en\d+$/i,
  /^eth\d+$/i,
];

export function ipv4ToInt(ip: string): number | null {
  const parts = ip.split(".");
  if (parts.length !== 4) return null;
  let acc = 0;
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) return null;
    const n = Number(part);
    if (n < 0 || n > 255) return null;
    acc = ((acc << 8) | n) >>> 0;
  }
  return acc;
}

export function intToIpv4(num: number): string {
  return [
    (num >>> 24) & 0xff,
    (num >>> 16) & 0xff,
    (num >>> 8) & 0xff,
    num & 0xff,
  ].join(".");
}

/** 过滤回环、APIPA (169.254/16)、CGNAT/Tailscale (100.64/10)、代理 Fake-IP/TUN (198.18/15) */
export function isUsableLanIpv4(ip: string): boolean {
  const n = ipv4ToInt(ip);
  if (n === null) return false;
  const a = (n >>> 24) & 0xff;
  const b = (n >>> 16) & 0xff;
  if (a === 127 || a === 0) return false;
  if (a === 169 && b === 254) return false;
  if (a === 198 && (b === 18 || b === 19)) return false;
  if (a === 100 && b >= 64 && b <= 127) return false;
  // 仅保留 RFC 1918 私有局域网段
  if (a === 10) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  return false;
}

export function computeBroadcastAddress(address: string, netmask: string): string {
  const ipInt = ipv4ToInt(address);
  const maskInt = ipv4ToInt(netmask);
  if (ipInt === null || maskInt === null) return "255.255.255.255";
  const bcast = ((ipInt & maskInt) | (~maskInt >>> 0)) >>> 0;
  return intToIpv4(bcast);
}

export function isVirtualInterfaceName(name: string): boolean {
  return VIRTUAL_INTERFACE_PATTERNS.some((re) => re.test(name));
}

export function scoreInterface(name: string, address: string): number {
  let score = 0;
  if (isVirtualInterfaceName(name)) score -= 100;
  if (PREFERRED_INTERFACE_PATTERNS.some((re) => re.test(name))) score += 40;
  if (address.startsWith("192.168.")) score += 25;
  else if (address.startsWith("10.")) score += 15;
  else if (address.startsWith("172.")) score += 10;
  return score;
}

/** 从操作系统或注入的网络接口表中筛选最优物理局域网网卡 */
export function listLanInterfaces(
  interfaces: NodeJS.Dict<os.NetworkInterfaceInfo[]> = os.networkInterfaces(),
): LanInterfaceCandidate[] {
  const results: LanInterfaceCandidate[] = [];
  for (const [name, infos] of Object.entries(interfaces)) {
    if (!infos) continue;
    for (const info of infos) {
      const isV4 = info.family === "IPv4" || (info.family as unknown) === 4;
      if (!isV4 || info.internal) continue;
      if (!isUsableLanIpv4(info.address)) continue;
      if (isVirtualInterfaceName(name)) continue;
      results.push({
        name,
        address: info.address,
        netmask: info.netmask,
        broadcastAddress: computeBroadcastAddress(info.address, info.netmask),
        score: scoreInterface(name, info.address),
      });
    }
  }
  results.sort((a, b) => b.score - a.score || a.name.localeCompare(b.name));
  return results;
}

export function pickPrimaryLanInterface(
  interfaces?: NodeJS.Dict<os.NetworkInterfaceInfo[]>,
): LanInterfaceCandidate | null {
  return listLanInterfaces(interfaces)[0] ?? null;
}
