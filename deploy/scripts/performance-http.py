#!/usr/bin/env python3
"""Bounded, authenticated GET probe for a disposable local LicitaHub stack."""

from __future__ import annotations

import argparse
import math
import re
import statistics
import stat
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def percentile(values: list[float], fraction: float) -> float:
    ordered = sorted(values)
    return ordered[max(0, math.ceil(fraction * len(ordered)) - 1)]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="Local disposable API, for example http://127.0.0.1:18080")
    parser.add_argument("--headers-file", required=True, type=Path, help="0600 file with Authorization and workspace headers")
    parser.add_argument("--path", action="append", required=True, help="Read-only API path; repeat for each endpoint")
    parser.add_argument("--users", type=int, default=1, help="Concurrent workers, maximum 20")
    parser.add_argument("--iterations", type=int, default=20, help="Requests per worker per path, maximum 100")
    parser.add_argument("--timeout", type=float, default=10.0, help="Per-request timeout in seconds, maximum 30")
    args = parser.parse_args()

    base = urllib.parse.urlsplit(args.base_url)
    if base.scheme not in {"http", "https"} or base.hostname not in {"localhost", "127.0.0.1", "::1"}:
        parser.error("base URL must target localhost/loopback; external load is prohibited")
    if base.username or base.password or base.query or base.fragment:
        parser.error("base URL must not contain credentials, query, or fragment")
    if not 1 <= args.users <= 20 or not 1 <= args.iterations <= 100:
        parser.error("users must be 1..20 and iterations 1..100")
    if not 0 < args.timeout <= 30 or not args.path or len(args.path) > 20:
        parser.error("timeout must be <=30s and provide 1..20 paths")
    if args.users * args.iterations * len(args.path) > 10_000:
        parser.error("request budget exceeds 10,000; reduce users, iterations, or paths")
    for path in args.path:
        parsed = urllib.parse.urlsplit(path)
        if not path.startswith("/") or parsed.scheme or parsed.netloc or ".." in parsed.path.split("/"):
            parser.error(f"path must be a same-origin absolute API path: {path!r}")

    try:
        mode = stat.S_IMODE(args.headers_file.stat().st_mode)
        if mode & 0o077:
            parser.error("headers file must have permissions 0600 or stricter")
        raw_headers = args.headers_file.read_text(encoding="utf-8")
    except OSError as exc:
        parser.error(f"cannot read protected headers file: {exc}")

    headers: dict[str, str] = {}
    for line in raw_headers.splitlines():
        if not line.strip():
            continue
        name, separator, value = line.partition(":")
        if not separator or not re.fullmatch(r"[A-Za-z0-9-]+", name.strip()) or not value.strip():
            parser.error("headers file has an invalid header line")
        headers[name.strip()] = value.strip()
    if not any(name.lower() == "authorization" for name in headers):
        parser.error("headers file must contain Authorization")

    opener = urllib.request.build_opener(NoRedirect)
    latencies: list[float] = []
    errors = 0
    lock = threading.Lock()
    start = time.perf_counter()

    def worker() -> None:
        nonlocal errors
        for _ in range(args.iterations):
            for path in args.path:
                request = urllib.request.Request(
                    urllib.parse.urlunsplit((base.scheme, base.netloc, base.path.rstrip("/") + path, "", "")),
                    headers=headers,
                    method="GET",
                )
                before = time.perf_counter()
                try:
                    with opener.open(request, timeout=args.timeout) as response:
                        response.read(1)
                        failed = response.status >= 400
                except urllib.error.HTTPError as exc:
                    failed = exc.code >= 400
                    exc.close()
                except (urllib.error.URLError, TimeoutError, OSError):
                    failed = True
                elapsed = time.perf_counter() - before
                with lock:
                    latencies.append(elapsed)
                    errors += int(failed)

    with ThreadPoolExecutor(max_workers=args.users) as pool:
        futures = [pool.submit(worker) for _ in range(args.users)]
        for future in as_completed(futures):
            future.result()

    duration = time.perf_counter() - start
    samples = len(latencies)
    print(f"samples={samples} errors={errors} error_rate={errors / samples:.2%} duration_s={duration:.3f}")
    print(
        "latency_ms "
        f"mean={statistics.fmean(latencies) * 1000:.2f} "
        f"median={statistics.median(latencies) * 1000:.2f} "
        f"p95={percentile(latencies, 0.95) * 1000:.2f} "
        f"p99={percentile(latencies, 0.99) * 1000:.2f} "
        f"throughput_rps={samples / duration:.2f}"
    )
    return int(errors > 0)


if __name__ == "__main__":
    raise SystemExit(main())
