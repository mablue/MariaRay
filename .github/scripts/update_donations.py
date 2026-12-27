#!/usr/bin/env python3
"""
MariaRay Donation Progress Tracker & SVG Card Generator.

Reads public wallet addresses from wallets.txt, fetches public read-only
on-chain balances (ZERO API keys, ZERO secrets, ZERO private keys), updates
.github/donation_state.json, renders assets/donation-progress.svg, and
refreshes the bounded donation stats block inside README.md.

When a milestone tier is reached, the tracker automatically marks it
completed and advances to the next tier (and expands indefinitely past
the preset milestones in +$2,500 increments).
"""

from __future__ import annotations

import datetime as dt
import html
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
WALLETS_FILE = ROOT / "wallets.txt"
STATE_FILE = ROOT / ".github" / "donation_state.json"
SVG_FILE = ROOT / "assets" / "donation-progress.svg"
README_FILE = ROOT / "README.md"

START_MARKER = "<!-- DONATION_STATS_START -->"
END_MARKER = "<!-- DONATION_STATS_END -->"

# Smart contract addresses (public constants)
TRC20_USDT_CONTRACT = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
BEP20_USDT_CONTRACT = "0x55d398326f99059fF775485246999027B3197955"
SOL_USDT_MINT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"

# Auto-advancing milestone tiers (USD)
BASE_TIERS: list[tuple[float, str, str]] = [
    (25.0, "Tier 1 · Coffee & CI", "قـهوه و سرورهای بیلد"),
    (100.0, "Tier 2 · Relay & Stability", "پایداری و رله‌ها"),
    (250.0, "Tier 3 · Multi-Platform", "نسخه‌های دسکتاپ و iOS"),
    (500.0, "Tier 4 · Anti-DPI & Mesh", "تحقیق ضد سانسور و مش"),
    (1000.0, "Tier 5 · Open Access", "توسعه آزاد و پایدار"),
    (2500.0, "Tier 6 · Community Infra", "زیرساخت کامل جامعه"),
]

DEFAULT_PRICES: dict[str, float] = {
    "BTC": 95000.0,
    "LTC": 100.0,
    "TON": 5.5,
    "SOL": 180.0,
    "USDT": 1.0,
}

USER_AGENT = "MariaRay-DonationTracker/1.0 (+https://github.com/mablue/MariaRay)"
TIMEOUT_SEC = 12


def http_get_json(url: str) -> Any | None:
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT_SEC) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return json.loads(raw)
    except Exception as exc:
        print(f"[warn] GET {url} failed: {exc}", file=sys.stderr)
        return None


def http_post_json(url: str, payload: dict[str, Any]) -> Any | None:
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        headers={
            "User-Agent": USER_AGENT,
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT_SEC) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return json.loads(raw)
    except Exception as exc:
        print(f"[warn] POST {url} failed: {exc}", file=sys.stderr)
        return None


def parse_wallets(path: Path) -> dict[str, str]:
    wallets: dict[str, str] = {}
    if not path.exists():
        return wallets
    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        k = k.strip()
        v = v.strip()
        if k in {
            "USDT_TON",
            "TON",
            "USDT_TRC20",
            "USDT_BEP20",
            "USDT_SOL",
            "SOL",
            "LTC",
            "BTC",
        } and v:
            wallets[k] = v
    return wallets


def load_state() -> dict[str, Any]:
    if STATE_FILE.exists():
        try:
            return json.loads(STATE_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass
    return {
        "updated_at": "",
        "prices_usd": dict(DEFAULT_PRICES),
        "balances": {
            "BTC": 0.0,
            "LTC": 0.0,
            "TON": 0.0,
            "SOL": 0.0,
            "USDT_TON": 0.0,
            "USDT_TRC20": 0.0,
            "USDT_BEP20": 0.0,
            "USDT_SOL": 0.0,
        },
        "peak_balances": {},
        "total_usd": 0.0,
        "peak_total_usd": 0.0,
        "last_fetch_ok": 0,
        "last_fetch_total": 0,
    }


def fetch_prices(fallback: dict[str, float]) -> tuple[dict[str, float], bool]:
    url = (
        "https://api.coingecko.com/api/v3/simple/price"
        "?ids=bitcoin,litecoin,the-open-network,solana,tether&vs_currencies=usd"
    )
    data = http_get_json(url)
    if not isinstance(data, dict):
        return dict(fallback), False
    prices = dict(fallback)
    mapping = {
        "bitcoin": "BTC",
        "litecoin": "LTC",
        "the-open-network": "TON",
        "solana": "SOL",
        "tether": "USDT",
    }
    updated = False
    for cg_id, sym in mapping.items():
        val = data.get(cg_id, {}).get("usd")
        if isinstance(val, (int, float)) and val > 0:
            prices[sym] = float(val)
            updated = True
    return prices, updated


def fetch_btc_received(addr: str) -> float | None:
    for base in ("https://mempool.space/api", "https://blockstream.info/api"):
        data = http_get_json(f"{base}/address/{urllib.parse.quote(addr)}")
        if isinstance(data, dict):
            stats = data.get("chain_stats") or {}
            funded = stats.get("funded_txo_sum")
            if isinstance(funded, (int, float)):
                return max(0.0, float(funded) / 1e8)
    return None


def fetch_ltc_received(addr: str) -> float | None:
    data = http_get_json(f"https://litecoinspace.org/api/address/{urllib.parse.quote(addr)}")
    if isinstance(data, dict):
        stats = data.get("chain_stats") or {}
        funded = stats.get("funded_txo_sum")
        if isinstance(funded, (int, float)):
            return max(0.0, float(funded) / 1e8)
    bc = http_get_json(f"https://api.blockcypher.com/v1/ltc/main/addrs/{urllib.parse.quote(addr)}/balance")
    if isinstance(bc, dict) and isinstance(bc.get("total_received"), (int, float)):
        return max(0.0, float(bc["total_received"]) / 1e8)
    return None


def fetch_ton_and_usdt(addr: str) -> tuple[float | None, float | None]:
    ton_bal: float | None = None
    usdt_bal: float | None = None
    q = urllib.parse.quote(addr)
    acc = http_get_json(f"https://tonapi.io/v2/accounts/{q}")
    if isinstance(acc, dict) and isinstance(acc.get("balance"), (int, float)):
        ton_bal = max(0.0, float(acc["balance"]) / 1e9)
    jettons = http_get_json(f"https://tonapi.io/v2/accounts/{q}/jettons")
    if isinstance(jettons, dict) and isinstance(jettons.get("balances"), list):
        total = 0.0
        for item in jettons["balances"]:
            if not isinstance(item, dict):
                continue
            meta = item.get("jetton") or {}
            sym = str(meta.get("symbol", "")).upper()
            name = str(meta.get("name", "")).upper()
            decimals = int(meta.get("decimals", 6) or 6)
            if sym in ("USDT", "USD₮") or "TETHER" in name:
                raw_bal = item.get("balance", "0")
                try:
                    total += max(0.0, float(raw_bal) / (10 ** decimals))
                except ValueError:
                    pass
        usdt_bal = total
    return ton_bal, usdt_bal


def fetch_trc20_usdt(addr: str) -> float | None:
    data = http_get_json(f"https://api.trongrid.io/v1/accounts/{urllib.parse.quote(addr)}")
    if not isinstance(data, dict) or not isinstance(data.get("data"), list):
        return None
    if not data["data"]:
        return 0.0
    account = data["data"][0]
    trc20_list = account.get("trc20") or []
    total = 0.0
    if isinstance(trc20_list, list):
        for entry in trc20_list:
            if isinstance(entry, dict) and TRC20_USDT_CONTRACT in entry:
                try:
                    total += max(0.0, float(entry[TRC20_USDT_CONTRACT]) / 1e6)
                except ValueError:
                    pass
    return total


def fetch_bep20_usdt(addr: str) -> float | None:
    clean = addr.strip().lower()
    if clean.startswith("0x"):
        clean = clean[2:]
    if len(clean) != 40 or not re.fullmatch(r"[0-9a-f]{40}", clean):
        return None
    call_data = "0x70a08231" + clean.rjust(64, "0")
    payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "eth_call",
        "params": [{"to": BEP20_USDT_CONTRACT, "data": call_data}, "latest"],
    }
    for rpc in ("https://bsc-dataseed.binance.org/", "https://bsc-dataseed1.defibit.io/"):
        res = http_post_json(rpc, payload)
        if isinstance(res, dict) and isinstance(res.get("result"), str):
            raw = res["result"]
            if raw.startswith("0x") and len(raw) > 2:
                try:
                    return max(0.0, int(raw, 16) / 1e18)
                except ValueError:
                    pass
    return None


def fetch_sol_and_usdt(addr: str) -> tuple[float | None, float | None]:
    sol_bal: float | None = None
    usdt_bal: float | None = None
    rpc = "https://api.mainnet-beta.solana.com"
    res1 = http_post_json(rpc, {"jsonrpc": "2.0", "id": 1, "method": "getBalance", "params": [addr]})
    if isinstance(res1, dict):
        val = (res1.get("result") or {}).get("value")
        if isinstance(val, (int, float)):
            sol_bal = max(0.0, float(val) / 1e9)
    res2 = http_post_json(
        rpc,
        {
            "jsonrpc": "2.0",
            "id": 2,
            "method": "getTokenAccountsByOwner",
            "params": [
                addr,
                {"mint": SOL_USDT_MINT},
                {"encoding": "jsonParsed"},
            ],
        },
    )
    if isinstance(res2, dict):
        entries = (res2.get("result") or {}).get("value")
        if isinstance(entries, list):
            total = 0.0
            for item in entries:
                try:
                    amt = (
                        item["account"]["data"]["parsed"]["info"]["tokenAmount"]["uiAmount"]
                    )
                    if isinstance(amt, (int, float)):
                        total += max(0.0, float(amt))
                except (KeyError, TypeError):
                    pass
            usdt_bal = total
    return sol_bal, usdt_bal


def resolve_milestone(total_usd: float) -> dict[str, Any]:
    """Return active auto-advancing tier info for total_usd."""
    tiers = list(BASE_TIERS)
    while total_usd >= tiers[-1][0]:
        next_target = tiers[-1][0] + 2500.0
        idx = len(tiers) + 1
        tiers.append((next_target, f"Tier {idx} · Global Expansion", "گسترش جهانی"))

    prev_target = 0.0
    completed: list[tuple[float, str]] = []
    for target, label, label_fa in tiers:
        if total_usd >= target:
            completed.append((target, label))
            prev_target = target
            continue
        span = max(target - prev_target, 1.0)
        progress_pct = max(0.0, min(100.0, ((total_usd - prev_target) / span) * 100.0))
        overall_pct = max(0.0, min(100.0, (total_usd / target) * 100.0))
        remaining = max(0.0, target - total_usd)
        return {
            "current_target": target,
            "prev_target": prev_target,
            "label": label,
            "label_fa": label_fa,
            "tier_index": len(completed) + 1,
            "progress_pct": round(progress_pct, 1),
            "overall_pct": round(overall_pct, 1),
            "remaining_usd": round(remaining, 2),
            "completed_tiers": [t[0] for t in completed],
            "next_target": tiers[len(completed) + 1][0]
            if len(completed) + 1 < len(tiers)
            else target + 2500.0,
            "display_tiers": [
                (t[0], t[1].split("·")[0].strip(), total_usd >= t[0])
                for t in tiers[:6]
            ],
        }
    # Fallback unreachable
    t = tiers[-1]
    return {
        "current_target": t[0],
        "prev_target": 0.0,
        "label": t[1],
        "label_fa": t[2],
        "tier_index": len(tiers),
        "progress_pct": 100.0,
        "overall_pct": 100.0,
        "remaining_usd": 0.0,
        "completed_tiers": [x[0] for x in tiers[:-1]],
        "next_target": t[0] + 2500.0,
        "display_tiers": [(x[0], x[1].split("·")[0].strip(), True) for x in tiers[:6]],
    }


def fmt_usd(val: float) -> str:
    if val >= 1000 and abs(val - round(val)) < 0.005:
        return f"${val:,.0f}"
    if val >= 100 and abs(val - round(val)) < 0.005:
        return f"${val:,.0f}"
    return f"${val:,.2f}"


def fmt_coin(val: float, max_dec: int = 4) -> str:
    if val <= 0:
        return "0"
    if val >= 100:
        return f"{val:,.2f}"
    text = f"{val:.{max_dec}f}".rstrip("0").rstrip(".")
    return text or "0"


def render_svg(state: dict[str, Any], milestone: dict[str, Any]) -> str:
    total = float(state.get("peak_total_usd", state.get("total_usd", 0.0)))
    target = float(milestone["current_target"])
    pct = float(milestone["overall_pct"])
    bar_pct = float(milestone["progress_pct"])
    remaining = float(milestone["remaining_usd"])
    tier_label = html.escape(milestone["label"])
    next_target = float(milestone["next_target"])
    updated_at = html.escape(state.get("updated_at", "Pending sync"))

    prices = state.get("prices_usd", DEFAULT_PRICES)
    peak = state.get("peak_balances", state.get("balances", {}))

    btc_amt = float(peak.get("BTC", 0.0))
    ltc_amt = float(peak.get("LTC", 0.0))
    ton_amt = float(peak.get("TON", 0.0))
    sol_amt = float(peak.get("SOL", 0.0))
    usdt_ton = float(peak.get("USDT_TON", 0.0))
    usdt_trc = float(peak.get("USDT_TRC20", 0.0))
    usdt_bep = float(peak.get("USDT_BEP20", 0.0))
    usdt_sol = float(peak.get("USDT_SOL", 0.0))
    usdt_total = usdt_ton + usdt_trc + usdt_bep + usdt_sol

    # Progress bar geometry (full inner width = 768px)
    bar_x = 46
    bar_y = 148
    bar_w = 768
    bar_h = 22
    fill_w = max(14.0 if total > 0 else 0.0, (bar_pct / 100.0) * bar_w)
    fill_w = min(bar_w, fill_w)

    # Milestone chips (6 pills across row)
    chip_y = 186
    chip_w = 118
    chip_gap = 12
    chips_svg = []
    for idx, (t_val, _short_name, done) in enumerate(milestone["display_tiers"]):
        cx = bar_x + idx * (chip_w + chip_gap)
        is_active = abs(t_val - target) < 0.01 and not done
        if done:
            bg = "#064E3B"
            stroke = "#10B981"
            txt = "#6EE7B7"
            prefix = "✓ "
        elif is_active:
            bg = "#1E1B4B"
            stroke = "#22D3EE"
            txt = "#67E8F9"
            prefix = "◎ "
        else:
            bg = "#111827"
            stroke = "#263044"
            txt = "#64748B"
            prefix = ""
        chips_svg.append(
            f'<rect x="{cx}" y="{chip_y}" width="{chip_w}" height="30" rx="15" '
            f'fill="{bg}" stroke="{stroke}" stroke-width="1.2"/>'
            f'<text x="{cx + chip_w / 2:.1f}" y="{chip_y + 19}" '
            f'font-family="Segoe UI, Inter, Arial, sans-serif" font-size="12" font-weight="700" '
            f'fill="{txt}" text-anchor="middle">{html.escape(prefix + fmt_usd(t_val))}</text>'
        )

    # 5 asset breakdown cards
    assets = [
        ("USDT (4 Nets)", f"{fmt_coin(usdt_total, 2)} USDT", fmt_usd(usdt_total * float(prices.get("USDT", 1.0))), "#10B981"),
        ("Bitcoin", f"{fmt_coin(btc_amt, 5)} BTC", fmt_usd(btc_amt * float(prices.get("BTC", 0.0))), "#F59E0B"),
        ("TON", f"{fmt_coin(ton_amt, 2)} TON", fmt_usd(ton_amt * float(prices.get("TON", 0.0))), "#38BDF8"),
        ("Solana", f"{fmt_coin(sol_amt, 3)} SOL", fmt_usd(sol_amt * float(prices.get("SOL", 0.0))), "#A78BFA"),
        ("Litecoin", f"{fmt_coin(ltc_amt, 3)} LTC", fmt_usd(ltc_amt * float(prices.get("LTC", 0.0))), "#94A3B8"),
    ]
    card_y = 234
    card_w = 144
    card_gap = 12
    cards_svg = []
    for i, (name, amt_str, usd_str, accent) in enumerate(assets):
        x = bar_x + i * (card_w + card_gap)
        cards_svg.append(
            f'<rect x="{x}" y="{card_y}" width="{card_w}" height="68" rx="12" '
            f'fill="#0F172A" fill-opacity="0.88" stroke="#1E293B" stroke-width="1"/>'
            f'<circle cx="{x + 16}" cy="{card_y + 18}" r="4.5" fill="{accent}"/>'
            f'<text x="{x + 26}" y="{card_y + 22}" '
            f'font-family="Segoe UI, Inter, Arial, sans-serif" font-size="11.5" font-weight="600" '
            f'fill="#CBD5E1">{html.escape(name)}</text>'
            f'<text x="{x + 13}" y="{card_y + 42}" '
            f'font-family="ui-monospace, SFMono-Regular, Menlo, monospace" font-size="13" font-weight="700" '
            f'fill="#F8FAFC">{html.escape(amt_str)}</text>'
            f'<text x="{x + 13}" y="{card_y + 58}" '
            f'font-family="Segoe UI, Inter, Arial, sans-serif" font-size="10.5" font-weight="500" '
            f'fill="#64748B">≈ {html.escape(usd_str)}</text>'
        )

    bar_fill_svg = ""
    if fill_w > 0:
        bar_fill_svg = (
            f'<rect x="{bar_x}" y="{bar_y}" width="{fill_w:.1f}" height="{bar_h}" rx="11" '
            f'fill="url(#barGrad)" filter="url(#glow)"/>'
            f'<rect x="{bar_x}" y="{bar_y}" width="{fill_w:.1f}" height="8" rx="4" '
            f'fill="#FFFFFF" fill-opacity="0.22"/>'
        )
    else:
        # Subtle starter shimmer marker so empty bar still looks alive & inviting
        bar_fill_svg = (
            f'<rect x="{bar_x + 2}" y="{bar_y + 2}" width="18" height="{bar_h - 4}" rx="9" '
            f'fill="url(#barGrad)" fill-opacity="0.45"/>'
        )

    next_label = f"Next auto-goal after {fmt_usd(target)}: {fmt_usd(next_target)}"

    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="860" height="344" viewBox="0 0 860 344" role="img" aria-label="MariaRay Community Donation Progress">
  <defs>
    <linearGradient id="bgGrad" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#070B14"/>
      <stop offset="52%" stop-color="#0D1326"/>
      <stop offset="100%" stop-color="#140D24"/>
    </linearGradient>
    <radialGradient id="orbCyan" cx="14%" cy="18%" r="48%">
      <stop offset="0%" stop-color="#22D3EE" stop-opacity="0.26"/>
      <stop offset="100%" stop-color="#22D3EE" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbRose" cx="88%" cy="16%" r="44%">
      <stop offset="0%" stop-color="#FB7185" stop-opacity="0.24"/>
      <stop offset="100%" stop-color="#FB7185" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbViolet" cx="56%" cy="94%" r="50%">
      <stop offset="0%" stop-color="#8B5CF6" stop-opacity="0.20"/>
      <stop offset="100%" stop-color="#8B5CF6" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="barGrad" x1="0" y1="0" x2="1" y2="0">
      <stop offset="0%" stop-color="#22D3EE"/>
      <stop offset="52%" stop-color="#8B5CF6"/>
      <stop offset="100%" stop-color="#FB7185"/>
    </linearGradient>
    <linearGradient id="borderGrad" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#22D3EE" stop-opacity="0.55"/>
      <stop offset="50%" stop-color="#8B5CF6" stop-opacity="0.32"/>
      <stop offset="100%" stop-color="#FB7185" stop-opacity="0.50"/>
    </linearGradient>
    <filter id="glow" x="-10%" y="-40%" width="120%" height="180%">
      <feGaussianBlur stdDeviation="4" result="blur"/>
      <feMerge>
        <feMergeNode in="blur"/>
        <feMergeNode in="SourceGraphic"/>
      </feMerge>
    </filter>
  </defs>

  <!-- Card frame -->
  <rect x="2" y="2" width="856" height="340" rx="22" fill="url(#bgGrad)" stroke="url(#borderGrad)" stroke-width="1.5"/>
  <rect x="2" y="2" width="856" height="340" rx="22" fill="url(#orbCyan)"/>
  <rect x="2" y="2" width="856" height="340" rx="22" fill="url(#orbRose)"/>
  <rect x="2" y="2" width="856" height="340" rx="22" fill="url(#orbViolet)"/>

  <!-- Header -->
  <g transform="translate(46, 30)">
    <rect x="0" y="0" width="42" height="42" rx="12" fill="#1E1B4B" stroke="#FB7185" stroke-opacity="0.55" stroke-width="1.2"/>
    <text x="21" y="28" font-family="Segoe UI Emoji, Apple Color Emoji, sans-serif" font-size="21" text-anchor="middle">❤</text>
    <text x="56" y="19" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="20" font-weight="800" fill="#F8FAFC">Support MariaRay</text>
    <text x="56" y="38" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="12" font-weight="500" fill="#94A3B8">100% Free &amp; Open-Source · Auto-verified public on-chain milestones</text>
  </g>

  <!-- Active Tier Pill -->
  <rect x="596" y="33" width="218" height="34" rx="17" fill="#111827" fill-opacity="0.92" stroke="#22D3EE" stroke-opacity="0.6" stroke-width="1.2"/>
  <circle cx="614" cy="50" r="4.5" fill="#22D3EE"/>
  <text x="626" y="54" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="12" font-weight="700" fill="#67E8F9">{tier_label}</text>

  <!-- Big Numbers Row -->
  <text x="46" y="122" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="38" font-weight="900" fill="#FFFFFF">{html.escape(fmt_usd(total))}</text>
  <text x="46" y="138" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="12" font-weight="500" fill="#94A3B8">raised of {html.escape(fmt_usd(target))} current goal · {html.escape(fmt_usd(remaining))} to roll into next tier</text>

  <!-- Percentage Badge -->
  <rect x="708" y="92" width="106" height="40" rx="20" fill="#1E1B4B" stroke="url(#barGrad)" stroke-width="1.6"/>
  <text x="761" y="119" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="18" font-weight="900" fill="#F8FAFC" text-anchor="middle">{pct:.1f}%</text>

  <!-- Progress Bar Track -->
  <rect x="{bar_x}" y="{bar_y}" width="{bar_w}" height="{bar_h}" rx="11" fill="#111827" stroke="#263044" stroke-width="1.2"/>
  {bar_fill_svg}

  <!-- Auto-Advancing Milestone Chips -->
  {"".join(chips_svg)}

  <!-- Per-Asset Breakdown -->
  {"".join(cards_svg)}

  <!-- Footer -->
  <text x="46" y="324" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="11" fill="#64748B">{html.escape(next_label)}</text>
  <text x="814" y="324" font-family="Segoe UI, Inter, Arial, sans-serif" font-size="11" fill="#64748B" text-anchor="end">Last checked: {updated_at} · Every 3 days via GitHub Actions</text>
</svg>
'''


def build_readme_block(state: dict[str, Any], milestone: dict[str, Any]) -> str:
    total = float(state.get("peak_total_usd", state.get("total_usd", 0.0)))
    target = float(milestone["current_target"])
    remaining = float(milestone["remaining_usd"])
    pct = float(milestone["overall_pct"])
    next_target = float(milestone["next_target"])
    updated_at = state.get("updated_at", "Pending sync")
    tier_label = milestone["label"]
    completed_count = len(milestone["completed_tiers"])

    pct_badge = urllib.parse.quote(f"{pct:.1f}%")
    raised_badge = urllib.parse.quote(f"{fmt_usd(total)} / {fmt_usd(target)}")
    tier_badge = urllib.parse.quote(tier_label)

    lines = [
        START_MARKER,
        "<p align=\"center\">",
        f"  <img src=\"https://img.shields.io/badge/Active%20Goal-{tier_badge}-22D3EE?style=for-the-badge\" alt=\"Active Goal\"/>",
        f"  <img src=\"https://img.shields.io/badge/Raised-{raised_badge}-8B5CF6?style=for-the-badge\" alt=\"Raised\"/>",
        f"  <img src=\"https://img.shields.io/badge/Progress-{pct_badge}-FB7185?style=for-the-badge\" alt=\"Progress\"/>",
        "</p>",
        "",
        "| Metric | Value |",
        "|:---|:---|",
        f"| **Current Milestone / محدوده فعلی** | **{tier_label}** (`{fmt_usd(target)}`) |",
        f"| **Total Raised / کل حمایت‌های ثبت‌شده** | **`{fmt_usd(total)}`** ({pct:.1f}%) |",
        f"| **Remaining to Next Tier / باقی‌مانده تا محدوده بعدی** | **`{fmt_usd(remaining)}`** → auto-advances to **`{fmt_usd(next_target)}`** |",
        f"| **Completed Milestones / محدوده‌های تکمیل‌شده** | `{completed_count}` |",
        f"| **Last On-Chain Check / آخرین بررسی خودکار** | `{updated_at}` (auto-updated every 3 days) |",
        END_MARKER,
    ]
    return "\n".join(lines)


def update_readme(block: str) -> None:
    if not README_FILE.exists():
        return
    text = README_FILE.read_text(encoding="utf-8")
    if START_MARKER in text and END_MARKER in text:
        pattern = re.compile(
            re.escape(START_MARKER) + r".*?" + re.escape(END_MARKER),
            re.DOTALL,
        )
        new_text = pattern.sub(lambda _: block, text, count=1)
        if new_text != text:
            README_FILE.write_text(new_text, encoding="utf-8")


def main() -> int:
    wallets = parse_wallets(WALLETS_FILE)
    state = load_state()
    prev_balances: dict[str, float] = {
        k: float(v) for k, v in (state.get("balances") or {}).items()
    }
    peak_balances: dict[str, float] = {
        k: float(v) for k, v in (state.get("peak_balances") or prev_balances).items()
    }

    prices, price_ok = fetch_prices(state.get("prices_usd") or DEFAULT_PRICES)
    fetch_ok = 1 if price_ok else 0
    fetch_total = 1

    live: dict[str, float | None] = {}

    if "BTC" in wallets:
        fetch_total += 1
        live["BTC"] = fetch_btc_received(wallets["BTC"])
        if live["BTC"] is not None:
            fetch_ok += 1

    if "LTC" in wallets:
        fetch_total += 1
        live["LTC"] = fetch_ltc_received(wallets["LTC"])
        if live["LTC"] is not None:
            fetch_ok += 1

    # TON & USDT_TON share one public wallet — query once to avoid double-counting
    ton_addr = wallets.get("TON") or wallets.get("USDT_TON")
    if ton_addr:
        fetch_total += 2
        ton_val, usdt_ton_val = fetch_ton_and_usdt(ton_addr)
        live["TON"] = ton_val
        live["USDT_TON"] = usdt_ton_val
        if ton_val is not None:
            fetch_ok += 1
        if usdt_ton_val is not None:
            fetch_ok += 1

    if "USDT_TRC20" in wallets:
        fetch_total += 1
        live["USDT_TRC20"] = fetch_trc20_usdt(wallets["USDT_TRC20"])
        if live["USDT_TRC20"] is not None:
            fetch_ok += 1

    if "USDT_BEP20" in wallets:
        fetch_total += 1
        live["USDT_BEP20"] = fetch_bep20_usdt(wallets["USDT_BEP20"])
        if live["USDT_BEP20"] is not None:
            fetch_ok += 1

    # SOL & USDT_SOL share one public wallet — query once to avoid double-counting
    sol_addr = wallets.get("SOL") or wallets.get("USDT_SOL")
    if sol_addr:
        fetch_total += 2
        sol_val, usdt_sol_val = fetch_sol_and_usdt(sol_addr)
        live["SOL"] = sol_val
        live["USDT_SOL"] = usdt_sol_val
        if sol_val is not None:
            fetch_ok += 1
        if usdt_sol_val is not None:
            fetch_ok += 1

    # Merge safely: preserve previous/peak values on transient API errors or withdrawals
    new_balances: dict[str, float] = {}
    keys = [
        "BTC",
        "LTC",
        "TON",
        "SOL",
        "USDT_TON",
        "USDT_TRC20",
        "USDT_BEP20",
        "USDT_SOL",
    ]
    for k in keys:
        val = live.get(k)
        if val is not None:
            new_balances[k] = round(val, 8)
            peak_balances[k] = round(max(float(peak_balances.get(k, 0.0)), val), 8)
        else:
            new_balances[k] = round(float(prev_balances.get(k, 0.0)), 8)
            peak_balances[k] = round(float(peak_balances.get(k, new_balances[k])), 8)

    def calc_usd(bals: dict[str, float]) -> float:
        total = 0.0
        total += float(bals.get("BTC", 0.0)) * float(prices.get("BTC", 0.0))
        total += float(bals.get("LTC", 0.0)) * float(prices.get("LTC", 0.0))
        total += float(bals.get("TON", 0.0)) * float(prices.get("TON", 0.0))
        total += float(bals.get("SOL", 0.0)) * float(prices.get("SOL", 0.0))
        usdt_sum = (
            float(bals.get("USDT_TON", 0.0))
            + float(bals.get("USDT_TRC20", 0.0))
            + float(bals.get("USDT_BEP20", 0.0))
            + float(bals.get("USDT_SOL", 0.0))
        )
        total += usdt_sum * float(prices.get("USDT", 1.0))
        return round(total, 2)

    live_total_usd = calc_usd(new_balances)
    peak_total_usd = round(
        max(float(state.get("peak_total_usd", 0.0)), calc_usd(peak_balances), live_total_usd),
        2,
    )

    now_utc = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    new_state = {
        "updated_at": now_utc,
        "prices_usd": {k: round(float(v), 4) for k, v in prices.items()},
        "balances": new_balances,
        "peak_balances": peak_balances,
        "total_usd": live_total_usd,
        "peak_total_usd": peak_total_usd,
        "last_fetch_ok": fetch_ok,
        "last_fetch_total": fetch_total,
    }

    milestone = resolve_milestone(peak_total_usd)
    new_state["milestone"] = {
        "tier_index": milestone["tier_index"],
        "label": milestone["label"],
        "current_target": milestone["current_target"],
        "next_target": milestone["next_target"],
        "overall_pct": milestone["overall_pct"],
        "remaining_usd": milestone["remaining_usd"],
        "completed_tiers": milestone["completed_tiers"],
    }

    STATE_FILE.parent.mkdir(parents=True, exist_ok=True)
    STATE_FILE.write_text(json.dumps(new_state, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    SVG_FILE.parent.mkdir(parents=True, exist_ok=True)
    SVG_FILE.write_text(render_svg(new_state, milestone), encoding="utf-8")

    update_readme(build_readme_block(new_state, milestone))

    print(
        f"[ok] fetched {fetch_ok}/{fetch_total} endpoints | "
        f"total=${live_total_usd:.2f} | peak=${peak_total_usd:.2f} | "
        f"tier={milestone['label']} (${milestone['current_target']:.0f}, {milestone['overall_pct']:.1f}%)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
