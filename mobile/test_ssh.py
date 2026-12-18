"""Run with the Linux smoke binary and bundled modules. Requires Paramiko."""
import pathlib
import socket
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

import paramiko


def new_key(name):
    subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", name], check=True)
    return paramiko.Ed25519Key.from_private_key_file(name)


def connect(port, fingerprint, key):
    tr = paramiko.Transport(socket.create_connection(("127.0.0.1", port), timeout=5))
    try:
        tr.start_client(timeout=5)
        assert tr.get_remote_server_key().fingerprint == fingerprint
        tr.auth_publickey("instrument", key)
        return tr
    except Exception:
        tr.close()
        raise


def line(prefix):
    for text in proc.stdout:
        if text.startswith(prefix):
            return text.strip()
    raise EOFError("agent exited")


with tempfile.TemporaryDirectory() as directory, socket.socket() as occupied:
    key = new_key(directory + "/client")
    other = new_key(directory + "/other")
    try:
        occupied.bind(("0.0.0.0", 830))
        occupied.listen()
        can_bind = True
    except OSError:
        can_bind = False
    requested = sys.argv[3] if len(sys.argv) > 3 else "830"
    public = pathlib.Path(directory, "client.pub").read_text().strip()
    proc = subprocess.Popen([sys.argv[1], sys.argv[2], directory, public, requested],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    previous = None
    try:
        for cycle in range(2):
            assert line("status ") == "status 2"
            _, port, fingerprint = line("port ").split()
            expected = "830" if cycle and can_bind else "10830"
            assert port == (expected if requested == "830" else requested)
            print("Testing TCP", port)
            assert previous in (None, fingerprint)
            previous = fingerprint
            try:
                connect(int(port), fingerprint, other)
            except paramiko.AuthenticationException:
                pass
            else:
                raise AssertionError("unauthorized key accepted")
            with connect(int(port), fingerprint, key) as transport:
                channel = transport.open_session(timeout=5)
                try:
                    channel.invoke_shell()
                except paramiko.SSHException:
                    pass
                else:
                    raise AssertionError("shell allowed")
            with connect(int(port), fingerprint, key) as transport:
                channel = transport.open_session(timeout=5)
                channel.settimeout(5)
                channel.invoke_subsystem("netconf")
                marker = b"]]>]]>"
                base = "urn:ietf:params:xml:ns:netconf:base:1.0"

                def read():
                    data = bytearray()
                    while marker not in data:
                        buf = channel.recv(65536)
                        if not buf:
                            raise EOFError(data)
                        data.extend(buf)
                    return ET.fromstring(data.split(marker)[0])

                assert read().tag == f"{{{base}}}hello"
                hello = f'<hello xmlns="{base}"><capabilities><capability>urn:ietf:params:netconf:base:1.0</capability></capabilities></hello>'
                channel.sendall(hello.encode() + marker)
                for mid, op, result in [(1, "get", "data"), (2, "close-session", "ok")]:
                    channel.sendall(f'<rpc xmlns="{base}" message-id="{mid}"><{op}/></rpc>'.encode() + marker)
                    reply = read()
                    assert reply.find(f"{{{base}}}{result}") is not None, ET.tostring(reply)
            occupied.close()
            proc.stdin.write("\n")
            proc.stdin.flush()
        assert proc.wait(timeout=5) == 0
        print("SSH authentication, port fallback, host identity, NETCONF and restart passed")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()
            print(proc.stdout.read())
