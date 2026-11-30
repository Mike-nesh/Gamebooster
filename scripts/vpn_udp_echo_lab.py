#!/usr/bin/env python3
"""Isolated UDP echo for the disposable Gamebooster VPN lab probe.

Binds only to explicit private host IPv4 (or loopback). Never forwards,
retains payloads, or uploads packets. Device test sends synthetic nonces.
"""
import argparse
import ipaddress
import socket
import time

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=40455)
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--seconds", type=int, default=120)
    args = parser.parse_args()
    if args.port != 40455 or not 10 <= args.seconds <= 600:
        parser.error("Lab accepts only port 40455 and bounded duration")
    binding = ipaddress.ip_address(args.bind)
    if binding.version != 4 or not binding.is_private or binding.is_unspecified or binding.is_multicast:
        parser.error("Bind only to an explicit private LAN IPv4 or host loopback address")
    server = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    server.bind((args.bind, args.port))
    server.settimeout(0.6)
    deadline = time.monotonic() + args.seconds
    total = 0
    print("UDP_ECHO_LAB_READY port=40455 local_bind=" + args.bind, flush=True)
    try:
        while time.monotonic() < deadline:
            try:
                payload, address = server.recvfrom(128)
            except socket.timeout:
                continue
            if payload.startswith(b"GBUDP-ECHO-") and len(payload) <= 128:
                server.sendto(payload, address)
                total += 1
                print(f"UDP_ECHO_PACKET count={total} bytes={len(payload)}", flush=True)
    finally:
        server.close()
        print(f"UDP_ECHO_LAB_STOPPED packets={total}", flush=True)

if __name__ == "__main__":
    main()
