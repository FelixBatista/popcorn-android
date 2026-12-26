#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Private local tracker and seeder for authorized benchmark fixtures."""
import argparse
import ipaddress
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import re
import signal
import socket
import struct
import tempfile
import threading
from urllib.parse import parse_qs, urlparse

import libtorrent as lt


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('file', type=Path)
    parser.add_argument('--http-port', type=int, default=49300)
    parser.add_argument('--peer-port', type=int, default=49301)
    parser.add_argument('--peer-host', default='10.0.2.2', help='One advertised IPv4 address or a comma-separated address per peer')
    parser.add_argument('--listen-hosts', default='127.0.0.1', help='One bind IPv4 address or a comma-separated address per peer')
    parser.add_argument('--allow-lan', action='store_true', help='Allow binding private non-loopback addresses for multi-peer tests')
    parser.add_argument('--tracker-host', default='10.0.2.2', help='Tracker address as seen by the Android emulator')
    parser.add_argument('--rate', type=int, default=0, help='Upload bytes/s, 0 means unlimited')
    parser.add_argument('--variant-rate', type=int, default=0,
                        help='Upload bytes/s per variant, 0 means unlimited')
    parser.add_argument('--peers', type=int, default=1, help='Number of independent local seed sessions')
    args = parser.parse_args()
    if args.rate < 0 or args.variant_rate < 0:
        parser.error('Upload limits must be nonnegative')
    file = args.file.resolve(strict=True)
    storage = lt.file_storage()
    storage.add_file(file.name, file.stat().st_size)
    torrent = lt.create_torrent(storage, 256 * 1024, flags=lt.create_torrent.v1_only)
    torrent.set_priv(True)
    torrent.add_tracker(f'http://{args.tracker_host}:{args.http_port}/announce')
    lt.set_piece_hashes(torrent, str(file.parent))
    metadata = lt.bencode(torrent.generate())
    if not 1 <= args.peers <= 100 or args.peer_port + args.peers > 65536:
        parser.error('Invalid peer count or port range')
    try:
        def addresses(value):
            entries = [ipaddress.IPv4Address(part.strip()) for part in value.split(',')]
            if len(entries) == 1:
                entries *= args.peers
            if len(entries) != args.peers or any(address.is_multicast or address.is_unspecified for address in entries):
                raise ValueError('Provide one address or one per peer')
            return entries
        listen_hosts, peer_hosts = addresses(args.listen_hosts), addresses(args.peer_host)
        if any(not host.is_loopback and not (args.allow_lan and host.is_private) for host in listen_hosts):
            raise ValueError('Non-loopback binds require --allow-lan and private addresses')
    except ValueError as error:
        parser.error(str(error))
    seeds = []
    variants = {}
    lock = threading.RLock()
    temporary = tempfile.TemporaryDirectory(prefix='plan1-seed-')
    paused = False
    peers = b''
    for index, port in enumerate(range(args.peer_port, args.peer_port + args.peers)):
        session = lt.session({'listen_interfaces': f'{listen_hosts[index]}:{port}', 'enable_dht': False,
                              'enable_lsd': False, 'enable_upnp': False, 'enable_natpmp': False,
                              'ignore_limits_on_local_network': False,
                              'enable_incoming_utp': False, 'enable_outgoing_utp': False,
                              'allow_multiple_connections_per_ip': True,
                              'upload_rate_limit': max(0, args.rate)})
        params = lt.add_torrent_params()
        params.ti = lt.torrent_info(metadata)
        params.save_path = str(file.parent)
        params.flags = lt.torrent_flags.seed_mode
        handle = session.add_torrent(params)
        seeds.append((session, handle))
        peers += peer_hosts[index].packed + struct.pack('!H', port)

    def variant_metadata(variant):
        # A distinct single-file name changes the info hash and prevents old APKs from
        # reusing a complete cache in the active-transfer scenario. Content is identical.
        with lock:
            if variant not in variants:
                if len(variants) >= 100:
                    raise ValueError('Restart the seeder after 100 variants')
                name = 'plan1-' + variant + file.suffix
                link = Path(temporary.name) / name
                try:
                    os.link(file, link)
                except OSError:
                    os.symlink(file, link)
                data = lt.bdecode(metadata)
                data[b'info'][b'name'] = name.encode()
                encoded = lt.bencode(data)
                handles = []
                for session, _ in seeds:
                    params = lt.add_torrent_params()
                    params.ti = lt.torrent_info(encoded)
                    params.save_path = temporary.name
                    params.flags = lt.torrent_flags.seed_mode
                    handle = session.add_torrent(params)
                    if args.variant_rate:
                        handle.set_upload_limit(args.variant_rate)
                    if paused:
                        handle.pause()
                    handles.append(handle)
                variants[variant] = (encoded, handles)
            return variants[variant][0]

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            nonlocal paused
            url = urlparse(self.path)
            if url.path == '/fixture.torrent':
                variant = parse_qs(url.query).get('variant', [None])[0]
                if variant is not None and not re.fullmatch(r'[a-z0-9-]{1,48}', variant):
                    self.send_error(400)
                    return
                try:
                    body = variant_metadata(variant) if variant else metadata
                except (ValueError, OSError) as error:
                    self.send_error(409, str(error))
                    return
            elif url.path == '/announce':
                print(json.dumps({'announce': True, 'peers': args.peers}), flush=True)
                body = lt.bencode({b'interval': 10, b'peers': peers})
            elif url.path == '/control':
                query = parse_qs(url.query)
                with lock:
                    handles = [handle for _, handle in seeds] + [handle for _, group in variants.values() for handle in group]
                    if 'paused' in query:
                        paused = query['paused'][0] == '1'
                        for handle in handles:
                            handle.pause() if paused else handle.resume()
                    if 'rate' in query:
                        for session, _ in seeds:
                            session.apply_settings({'upload_rate_limit': max(0, int(query['rate'][0]))})
                    body = json.dumps({'uploaded': sum(handle.status().total_upload for handle in handles),
                                       'peers': sum(handle.status().num_peers for handle in handles),
                                       'torrentCount': len(handles),
                                       'variantUploadLimits': sorted({handle.upload_limit() for _, group in variants.values() for handle in group}),
                                       'pausedTorrents': sum(bool(handle.flags() & lt.torrent_flags.paused)
                                                             for handle in handles)}).encode()
            else:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, fmt, *values):
            pass

    server = ThreadingHTTPServer(('127.0.0.1', args.http_port), Handler)
    print(json.dumps({'ready': True, 'file': file.name, 'bytes': file.stat().st_size,
                      'torrent': f'http://127.0.0.1:{args.http_port}/fixture.torrent'}), flush=True)
    signal.signal(signal.SIGTERM, lambda *_: (_ for _ in ()).throw(KeyboardInterrupt()))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        for _, handles in variants.values():
            for (session, _), handle in zip(seeds, handles):
                session.remove_torrent(handle)
        for session, handle in seeds:
            session.remove_torrent(handle)
        temporary.cleanup()


if __name__ == '__main__':
    main()
