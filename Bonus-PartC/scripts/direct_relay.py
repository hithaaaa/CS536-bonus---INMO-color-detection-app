# Bonus-PartC
"""Temporary local bridge for direct Air2-to-laptop field trials.

The glasses sender posts JPEG binary WebSocket messages to /ingest. Trial
clients subscribe on /view. Run only on a trusted local Wi-Fi network and
stop after the experiment; this intentionally has no authentication.
"""

import argparse
import asyncio

import websockets


async def serve(host: str, port: int) -> None:
    viewers: set = set()
    sender_lock = asyncio.Lock()

    async def handler(socket):
        path = socket.request.path
        if path == "/view":
            viewers.add(socket)
            try:
                await socket.wait_closed()
            finally:
                viewers.discard(socket)
            return
        if path != "/ingest":
            await socket.close(code=1008, reason="Use /ingest or /view")
            return
        if sender_lock.locked():
            await socket.close(code=1013, reason="A sender is already connected")
            return
        async with sender_lock:
            print("Glasses sender connected", flush=True)
            try:
                async for message in socket:
                    if not isinstance(message, bytes):
                        continue
                    dead = []
                    for viewer in tuple(viewers):
                        try:
                            await viewer.send(message)
                        except websockets.exceptions.ConnectionClosed:
                            dead.append(viewer)
                    for viewer in dead:
                        viewers.discard(viewer)
            finally:
                print("Glasses sender disconnected", flush=True)

    async with websockets.serve(handler, host, port, max_size=16 * 1024 * 1024,
                                ping_interval=20, ping_timeout=20):
        print(f"Direct relay listening on {host}:{port}", flush=True)
        await asyncio.Future()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8080)
    args = parser.parse_args()
    try:
        asyncio.run(serve(args.host, args.port))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
