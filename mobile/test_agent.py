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
settings = camera + "-settings"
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
             f'version="1" user="netconf" address="127.0.0.1" magic="{magic}" transport="ssh" port="830" />')
        greeting = receive()
        assert greeting.tag == f"{{{base}}}hello"
        assert any((v.text or "").startswith(camera + "?") for v in greeting.iter())
        assert any((v.text or "").startswith(settings + "?") for v in greeting.iter())
        hello = (f'<hello xmlns="{base}"><capabilities><capability>'
             'urn:ietf:params:netconf:base:1.0</capability></capabilities></hello>')
        def rpc(mid, operation, error=False):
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
            assert (reply.find(f"{{{base}}}rpc-error") is not None) == error, ET.tostring(reply)[:800]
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
        sizes = rpc(26, selected(f'<name/><supported-resolution xmlns="{settings}"/>'))
        assert not sizes.findall(f".//{{{camera}}}image")
        reported = {entry.findtext(f"{{{camera}}}name"):
                    {item.text for item in entry.findall(f"{{{settings}}}supported-resolution")}
                    for entry in sizes.findall(f".//{{{camera}}}camera")}
        assert reported == {
                    "rear": {"640x480", "1280x720", "1920x1080"},
                    "front": {"640x480", "1280x720"}}, ET.tostring(sizes)[:800]

        caps = rpc(30, selected(f'<name/><focus-calibration xmlns="{settings}"/>'
                                f'<supported-focus-distance-mm xmlns="{settings}"/>'))
        assert not caps.findall(f".//{{{camera}}}image")
        by_name = {e.findtext(f"{{{camera}}}name"): e for e in caps.findall(f".//{{{camera}}}camera")}
        assert by_name["rear"].findtext(f"{{{settings}}}focus-calibration") == "approximate"
        presets = [int(v.text) for v in by_name["rear"].findall(f"{{{settings}}}supported-focus-distance-mm")]
        assert {0, 100, 500, 1000} <= set(presets) and min(filter(bool, presets)) == 100
        assert not by_name["front"].findall(f"{{{settings}}}supported-focus-distance-mm")

        def focus(mid):
            reply = rpc(mid, selected(f'<name/><last-focus xmlns="{settings}"/>'))
            assert not reply.findall(f".//{{{camera}}}image")
            return {entry.findtext(f"{{{camera}}}name"): entry.findtext(f"{{{settings}}}last-focus")
                    for entry in reply.findall(f".//{{{camera}}}camera")
                    if entry.find(f"{{{settings}}}last-focus") is not None}

        if pipeline:
            assert not focus(21)
        else:
            assert focus(21) == {"rear": "100", "front": "200"}
            view = rpc(25, """<get><filter type="xpath"
                       select="/cameras/camera[name='rear']/last-focus"/></get>""")
            assert view.findtext(f".//{{{settings}}}last-focus") == "100", ET.tostring(view)[:500]
            assert not view.findall(f".//{{{camera}}}image")

        def edit(children):
            return (f'<edit-config><target><candidate/></target><config>'
                    f'<camera-settings xmlns="{settings}" xmlns:nc="{base}">'
                    f'{children}</camera-settings></config></edit-config>')

        if not pipeline:
            rpc(10, edit('<camera><name>rear</name><resolution>640x480</resolution><manual-focus>0</manual-focus>'
                         '<manual-exposure><iso>200</iso><shutter-speed>8000</shutter-speed>'
                         '</manual-exposure><zoom-percent>150</zoom-percent></camera>'
                         '<camera><name>front</name><manual-focus>900</manual-focus></camera>'))
        first = images(rpc(3, selected("<name>rear</name><image/>")))
        if not pipeline:
            assert focus(22) == {"rear": "300", "front": "200"}
            rpc(11, "<commit/>")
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
        if pipeline:
            assert config.find(f".//{{{settings}}}camera") is None
        else:
            def parameters(image):
                return image[5:].split(bytes(1), 1)[0]

            assert parameters(first["rear"]) == b"-1,0,0,100,1920x1080"
            assert focus(23) == {"rear": "0", "front": "200"}
            assert parameters(second["rear"]) == b"0,200,8000,150,640x480"
            assert config.findtext(f".//{{{settings}}}iso") == "200"
            front = images(rpc(12, selected("<name>front</name><image/>")))
            assert parameters(front["front"]) == b"900,0,0,100,1280x720"
            assert config.findtext(f".//{{{settings}}}resolution") == "640x480"
            rpc(28, edit('<camera><name>rear</name><resolution>1920:1080</resolution></camera>'), error=True)
            rpc(27, edit('<camera><name>front</name><resolution>600x400</resolution></camera>'), error=True)
            rpc(13, edit('<camera><name>rear</name><manual-focus>1001</manual-focus></camera>'),
                error=True)
            rpc(14, "<discard-changes/>")
            rpc(15, edit('<camera nc:operation="delete"><name>rear</name></camera>'))
            rpc(16, "<commit/>")
            reset = images(rpc(17, selected("<name>rear</name><image/>")))
            assert parameters(reset["rear"]) == b"-1,0,0,100,1920x1080"
            rpc(18, edit('<camera><name>rear</name><manual-exposure><iso>100</iso>'
                         '</manual-exposure></camera>'), error=True)
            rpc(20, "<discard-changes/>")
            def distance(camera_name, mm):
                return edit(f'<camera nc:operation="replace"><name>{camera_name}</name>'
                            f'<focus-distance-mm>{mm}</focus-distance-mm></camera>')

            rpc(31, distance("rear", 99), error=True)
            rpc(32, distance("front", 500), error=True)
            rpc(33, "<discard-changes/>")
            for mid, mm, position in [(34, 500, 200), (38, 0, 0)]:
                rpc(mid, distance("rear", mm))
                rpc(mid+1, "<commit/>")
                photo = rpc(mid+2, selected(f'<name>rear</name><image/>'
                                           f'<last-focus-distance-mm xmlns="{settings}"/>'))
                assert photo.findtext(f".//{{{settings}}}last-focus-distance-mm") == str(mm)
                assert focus(mid+3)["rear"] == str(position)
            # The provider revokes access while this capture is in progress.
            revoked = images(rpc(6, selected("<name>rear</name><image/>")))
            assert not any(revoked.values())
            assert not focus(24)
            assert images(rpc(7, "<get/>")) == names
        assert rpc(8, "<close-session/>").find(f"{{{base}}}ok") is not None


with tempfile.TemporaryDirectory() as directory:
    proc = subprocess.Popen([sys.argv[1], sys.argv[2], directory],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                            env=dict(os.environ, YM_TEST_CAMERA="1", YM_TEST_REVOKE_AT="9"))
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
