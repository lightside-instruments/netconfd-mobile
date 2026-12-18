"""Exercise the private subsystem handoff, NETCONF 1.0 and agent restart."""
import base64
import os
import pathlib
import re
import socket
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

base = "urn:ietf:params:xml:ns:netconf:base:1.0"
camera = "urn:lsi:params:xml:ns:yang:lsi-camera"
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
        greeting = receive()
        assert greeting.tag == f"{{{base}}}hello"
        assert any((v.text or "").startswith(camera + "?") for v in greeting.iter())
        hello = (f'<hello xmlns="{base}"><capabilities><capability>'
             'urn:ietf:params:netconf:base:1.0</capability></capabilities></hello>')
        def rpc(mid, operation):
            message = f'<rpc xmlns="{base}" message-id="{mid}">{operation}</rpc>'
            if mid == 1 and pipeline:
                client.sendall(frame(hello) + frame(message))
            else:
                send(message)
            if mid == 1 and not pipeline:
                # Let the two image leaves fill the nonblocking Unix socket.
                time.sleep(0.25)
            reply = receive()
            assert reply.get("message-id") == str(mid)
            assert reply.find(f"{{{base}}}rpc-error") is None
            return reply

        def images(reply):
            assert reply.find(f"{{{base}}}data") is not None
            return {entry.findtext(f"{{{camera}}}name"):
                    base64.b64decode(entry.findtext(f"{{{camera}}}image", ""))
                    for entry in reply.findall(f".//{{{camera}}}camera")}

        def selected(children):
            return (f'<get><filter type="subtree"><cameras xmlns="{camera}">'
                    f'<camera>{children}</camera></cameras></filter></get>')

        if not pipeline:
            send(hello)
        complete = images(rpc(1, "<get/>"))
        names = images(rpc(2, selected("<name/>")))
        xpath = rpc(9, '<get><filter type="xpath" select="/cameras/camera/name"/></get>')
        assert images(xpath) == {"rear": b"", "front": b""}, ET.tostring(xpath)[:500]
        assert not xpath.findall(f".//{{{camera}}}image")
        first = images(rpc(3, selected("<name>rear</name><image/>")))
        second = images(rpc(4, selected("<name>rear</name><image/>")))
        if pipeline:
            # The second run must start with all grants revoked.
            assert complete == names == {"rear": b"", "front": b""}
            assert not any(first.values()) and not any(second.values())
        else:
            assert names == {"rear": b"", "front": b""}, names.keys()
            assert set(complete) == {"rear", "front"}
            assert set(first) == set(second) == {"rear"}
            for image, lens, serial in [(complete["rear"], 1, 1), (complete["front"], 2, 2),
                                        (first["rear"], 1, 3), (second["rear"], 1, 4)]:
                assert len(image) == 256 * 1024, len(image)
                assert image[:5] == bytes([255, 216, 0, lens, serial]), image[:5]
                assert image[-2:] == bytes([255, 217])
        config = rpc(5, "<get-config><source><running/></source></get-config>")
        assert not images(config)
        if not pipeline:
            # The provider revokes access while this capture is in progress.
            revoked = images(rpc(6, selected("<name>rear</name><image/>")))
            assert not any(revoked.values())
            assert images(rpc(7, "<get/>")) == names
        assert rpc(8, "<close-session/>").find(f"{{{base}}}ok") is not None


with tempfile.TemporaryDirectory() as directory:
    proc = subprocess.Popen([sys.argv[1], sys.argv[2], directory],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            env=dict(os.environ, YM_TEST_CAMERA="1", YM_TEST_REVOKE_AT="5"))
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
