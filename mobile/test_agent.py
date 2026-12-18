"""Exercise the private subsystem handoff, NETCONF 1.0 and agent restart."""
import pathlib
import re
import socket
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

base = "urn:ietf:params:xml:ns:netconf:base:1.0"
end = b"]]>]]>"
source = pathlib.Path(__file__).resolve().parents[2] / "yuma123-2.15/netconf"
magic = re.search(r'NCX_SERVER_MAGIC[^"]+"([^"]+)"', (source / "src/agt/agt.h").read_text())[1]


def exchange(path, pipeline):
    with socket.socket(socket.AF_UNIX) as client:
        client.settimeout(4)
        client.connect(path)

        def frame(message):
            return (b'<?xml version="1.0" encoding="UTF-8"?>\n' + message.encode() + b"\n" + end)

        def receive():
            data = bytearray()
            while end not in data:
                buf = client.recv(65536)
                if not buf:
                    raise EOFError(data)
                data.extend(buf)
            return ET.fromstring(data.split(end, 1)[0])

        send = lambda message: client.sendall(frame(message))
        send(f'<ncx-connect xmlns="http://netconfcentral.org/ns/yuma-ncx" '
             f'version="1" user="test" address="127.0.0.1" magic="{magic}" transport="ssh" port="830" />')
        assert receive().tag == f"{{{base}}}hello"
        hello = (f'<hello xmlns="{base}"><capabilities><capability>'
             'urn:ietf:params:netconf:base:1.0</capability></capabilities></hello>')
        if pipeline:
            client.sendall(frame(hello) + frame(f'<rpc xmlns="{base}" message-id="1"><get/></rpc>'))
        else:
            send(hello)
        for mid, operation, expected in [(1, "get", "data"), (2, "close-session", "ok")]:
            if mid != 1 or not pipeline:
                send(f'<rpc xmlns="{base}" message-id="{mid}"><{operation}/></rpc>')
            reply = receive()
            assert reply.get("message-id") == str(mid)
            assert reply.find(f"{{{base}}}{expected}") is not None, ET.tostring(reply)


with tempfile.TemporaryDirectory() as directory:
    proc = subprocess.Popen([sys.argv[1], sys.argv[2], directory],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    try:
        for _ in range(2):
            ready = next((line for line in proc.stdout if line.startswith(b"status ")), b"")
            assert ready.strip() == b"status 2", ready
            exchange(directory + "/s", pipeline=bool(_))
            proc.stdin.write(b"\n")
            proc.stdin.flush()
        assert proc.wait(timeout=5) == 0
        print("Two NETCONF sessions passed across restart")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()
            print(proc.stdout.read().decode())
