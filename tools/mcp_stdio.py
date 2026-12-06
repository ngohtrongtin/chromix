#!/usr/bin/env python3
"""Forward MCP stdio to an explicitly enabled Android Chrome userscript socket.

Run the adb forward command shown in Module settings > MCP first. This process
only relays protocol messages; stdout is reserved for the MCP client.
"""
import argparse
import json
import os
import socket
import sys
import threading


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=18765)
    parser.add_argument('--token', default=os.environ.get('CHROME_USERSCRIPTS_MCP_TOKEN'))
    args = parser.parse_args()
    if not args.token or not 1 <= args.port <= 65535:
        parser.error('A connection token and valid local forwarding port are required')
    with socket.create_connection(('127.0.0.1', args.port), timeout=5) as sock:
        sock.sendall((json.dumps({'auth': args.token}) + '\n').encode())
        reader = sock.makefile('rb')
        ack = reader.readline(4096)
        if not ack.endswith(b'\n') or json.loads(ack).get('authenticated') is not True:
            raise RuntimeError('MCP authentication failed')
        sock.settimeout(None)

        def transmit():
            try:
                while True:
                    line = sys.stdin.buffer.readline(2 * 1024 * 1024)
                    if not line:
                        sock.shutdown(socket.SHUT_WR)
                        return
                    if not line.endswith(b'\n'):
                        raise ValueError('MCP input exceeds 2 MiB')
                    sock.sendall(line)
            except (OSError, ValueError) as error:
                print(str(error), file=sys.stderr)
                try:
                    sock.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass

        thread = threading.Thread(target=transmit, daemon=True)
        thread.start()
        while True:
            line = reader.readline(8 * 1024 * 1024)
            if not line:
                break
            if not line.endswith(b'\n'):
                raise ValueError('MCP response exceeds 8 MiB')
            sys.stdout.buffer.write(line)
            sys.stdout.buffer.flush()


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, RuntimeError) as failure:
        print(f'MCP bridge: {failure}', file=sys.stderr)
        sys.exit(1)
