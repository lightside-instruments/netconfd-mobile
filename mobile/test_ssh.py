"""Run with the Linux smoke binary and bundled modules. Requires Paramiko."""
import base64
import os
import pathlib
import socket
import secrets
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

import paramiko


def new_key(name, kind):
    subprocess.run(["ssh-keygen", "-q", "-t", kind, "-N", "", "-f", name], check=True)
    cls = paramiko.RSAKey if kind == "rsa" else paramiko.Ed25519Key
    return cls.from_private_key_file(name)


def connect(port, fingerprint, key, disabled=(), user="netconf"):
    tr = paramiko.Transport(socket.create_connection(("127.0.0.1", port), timeout=5),
                            disabled_algorithms={"pubkeys": list(disabled)})
    try:
        tr.start_client(timeout=5)
        assert tr.get_remote_server_key().fingerprint == fingerprint
        if isinstance(key, str):
            tr.auth_password(user, key, fallback=False)
        else:
            tr.auth_publickey(user, key)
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
    kind = sys.argv[4] if len(sys.argv) > 4 else "ed25519"
    keytype = "rsa" if kind == "rsa" else "ed25519"
    key = new_key(directory + "/client", keytype)
    other = new_key(directory + "/other", keytype)
    use_password = kind in ("password", "both")
    try:
        occupied.bind(("0.0.0.0", 830))
        occupied.listen()
        can_bind = True
    except OSError:
        can_bind = False
    requested = sys.argv[3] if len(sys.argv) > 3 else "830"
    public = pathlib.Path(directory, "client.pub").read_text().strip()
    args = [sys.argv[1], sys.argv[2], directory, "" if kind == "password" else public, requested]
    if use_password:
        args.append("--password-stdin")
    proc = subprocess.Popen(args, env=dict(os.environ, YM_TEST_CAMERA="1"),
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    previous = None
    try:
        for cycle in range(2):
            if use_password:
                old_password = password if cycle else ""
                password = "ø🔐 " + secrets.token_hex(16)
                proc.stdin.write(password + "\n")
                proc.stdin.flush()
            assert line("status ") == "status 2"
            _, port, fingerprint = line("port ").split()
            expected = "830" if cycle and can_bind else "10830"
            assert port == (expected if requested == "830" else requested)
            print("Testing", kind, "on TCP", port)
            assert previous in (None, fingerprint)
            previous = fingerprint
            try:
                connect(int(port), fingerprint, other)
            except paramiko.AuthenticationException:
                pass
            else:
                raise AssertionError("unauthorized key accepted")
            rejected = [("netconf", ""), ("netconf", "wrong")]
            if kind != "password":
                rejected.append(("instrument", key))
            if use_password:
                rejected.append(("instrument", password))
                if cycle:
                    rejected.append(("netconf", old_password))
            for user, attempt in rejected:
                try:
                    connect(int(port), fingerprint, attempt, user=user)
                except paramiko.AuthenticationException:
                    pass
                else:
                    raise AssertionError("invalid credentials accepted")
            login = password if kind == "password" else key
            with connect(int(port), fingerprint, login) as transport:
                channel = transport.open_session(timeout=5)
                try:
                    channel.invoke_shell()
                except (paramiko.SSHException, EOFError):  # Server may close immediately after denial.
                    pass
                else:
                    raise AssertionError("shell allowed")
            disabled = ("rsa-sha2-512",) if kind == "rsa" and cycle else ()
            with connect(int(port), fingerprint, password if use_password else key, disabled) as transport:
                if kind == "rsa":
                    expected_sig = "rsa-sha2-256" if cycle else "rsa-sha2-512"
                    assert transport._agreed_pubkey_algorithm == expected_sig
                    assert "ssh-rsa" not in transport.server_extensions["server-sig-algs"].decode().split(",")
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
                    if op == "get":
                        images = reply.findall(".//{urn:lsi:params:xml:ns:yang:lsi-camera}image")
                        assert len(images) == (0 if cycle else 2)
                        for image in images:
                            raw = base64.b64decode(image.text)
                            assert len(raw) == 256 * 1024 and raw[-2:] == b"\xff\xd9"
                        monitoring = "{urn:ietf:params:xml:ns:yang:ietf-netconf-monitoring}"
                        users = reply.findall(f".//{monitoring}session/{monitoring}username")
                        assert any(user.text == "netconf" for user in users), [u.text for u in users]
            occupied.close()
            proc.stdin.write("\n")
            proc.stdin.flush()
        assert proc.wait(timeout=5) == 0
        print("SSH authentication, port selection, host identity, NETCONF and restart passed")
    finally:
        if proc.poll() is None:
            proc.kill()
            proc.wait()
            print(proc.stdout.read())
