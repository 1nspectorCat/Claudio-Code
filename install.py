#!/usr/bin/env python3
"""Claudio Code installer. Run it on the computer where Claude Code works:

    python install.py              everything on this computer, no server needed
    python install.py --server "https://IP:8443|TOKEN|PIN"
                                   use a relay on your own server
                                   (the line server/install-relay.sh prints)
    python install.py --check      is the phone connected?
    python install.py --uninstall  remove the hooks and the skill, stop the relay

Options: --lan (ignore Tailscale), --address IP, --port N, --voice NAME, --no-browser.

It writes only to ~/.claude: voice/, skills/voice-bridge/ and two hooks in settings.json
(a copy of the old file is kept next to it). No admin rights. Safe to run again: the
token and the certificate stay the same, so the phone stays connected.
"""
import argparse, base64, hashlib, io, ipaddress, json, os, re, secrets, shutil, signal, socket
import ssl, subprocess, sys, tarfile, time, urllib.parse, urllib.request, webbrowser

SRC = os.path.dirname(os.path.abspath(__file__))
HOME = os.environ.get("USERPROFILE") or os.path.expanduser("~")
CLAUDE = os.path.join(HOME, ".claude")
VOICE = os.path.join(CLAUDE, "voice")
RELAY = os.path.join(VOICE, "relay")
BRIDGE = os.path.join(VOICE, "bridge")
SKILL = os.path.join(CLAUDE, "skills", "voice-bridge")
SETTINGS = os.path.join(CLAUDE, "settings.json")
WIN = os.name == "nt"
VPY = os.path.join(VOICE, "venv", *(("Scripts", "python.exe") if WIN else ("bin", "python")))
APK = "https://github.com/1nspectorCat/Claudio-Code/releases/latest"
# The relay's only dependency; a pinned hash instead of requiring npm.
WS_URL = "https://registry.npmjs.org/ws/-/ws-8.23.4.tgz"
WS_SHA512 = "fCvBW950sCPQdxt9hnxMvBNfEuoVX+yoX47AfFV1lrNkH2UVa51ek9M44MbNYqJ8yL6akB3JNdzSYGjeDv3DMw=="
HOOK_FILES = ("voice/readback.py", "voice/relay_up.py")

def die(msg):
    sys.exit("\nERROR: " + msg)

def say(msg):
    print("- " + msg, flush=True)

def read_json(path):
    with open(path, encoding="utf-8-sig") as f:
        return json.load(f)

def write(path, text):
    path = os.path.realpath(path)           # a symlinked settings.json stays a symlink
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    if os.path.exists(path):
        shutil.copymode(path, tmp)
    os.replace(tmp, path)

def out(cmd, timeout=10):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, encoding="utf-8",
                           errors="replace", env=dict(os.environ, PYTHONUTF8="1"))
        return r.stdout.strip() if r.returncode == 0 else ""
    except (OSError, subprocess.SubprocessError):
        return ""

# ── Claude Code settings ─────────────────────────────────────────────────────
def load_settings():
    if not os.path.exists(SETTINGS):
        return {}
    try:
        s = read_json(SETTINGS)
        assert isinstance(s, dict) and isinstance(s.get("hooks", {}), dict)
        return s
    except (ValueError, AssertionError):
        die("%s is not valid JSON. Fix it first; nothing was changed." % SETTINGS)

def with_hooks(settings, add):
    """Our own entries are replaced, everything else stays as it is."""
    s = json.loads(json.dumps(settings))
    hooks = s.setdefault("hooks", {})
    for event in list(hooks):
        kept = []
        for group in hooks[event]:
            mine = [h for h in group.get("hooks", [])
                    if any(n in h.get("command", "").replace("\\", "/") for n in HOOK_FILES)]
            if mine:
                rest = [h for h in group["hooks"] if h not in mine]
                if not rest:
                    continue
                group = dict(group, hooks=rest)
            kept.append(group)
        hooks[event] = kept
        if not kept:
            del hooks[event]
    if add:
        for event, name in (("Stop", "readback.py"), ("SessionStart", "relay_up.py")):
            cmd = '"%s" "%s"' % (VPY.replace("\\", "/"), os.path.join(VOICE, name).replace("\\", "/"))
            hooks.setdefault(event, []).append(
                {"hooks": [{"type": "command", "command": cmd, "async": True}]})
    if not hooks:
        del s["hooks"]
    return s

def save_settings(old, new):
    if new == old:
        return
    if os.path.exists(SETTINGS):
        shutil.copy2(SETTINGS, SETTINGS + ".bak-claudio-" + time.strftime("%Y%m%d-%H%M%S"))
    write(SETTINGS, json.dumps(new, indent=2, ensure_ascii=False) + "\n")

# ── pieces ───────────────────────────────────────────────────────────────────
def host_pip():
    """On Windows this Python's own pip (22.3+) fills the venv, which skips a slow ensurepip."""
    if not WIN:
        return False
    v = out([sys.executable, "-m", "pip", "--version"], 60).split()
    return len(v) > 1 and tuple(int(x) for x in v[1].split(".")[:2] if x.isdigit()) >= (22, 3)

def make_venv():
    if out([VPY, "-c", "print(1)"], 60):
        return
    say("creating a private Python environment")
    cmd = [sys.executable, "-m", "venv", "--clear", os.path.join(VOICE, "venv")]
    if host_pip():
        cmd.insert(3, "--without-pip")
    if subprocess.run(cmd).returncode:
        die("python could not create a venv. On Debian/Ubuntu: sudo apt install python3-venv")

def pip(*pkgs):
    cmd = ([sys.executable, "-m", "pip", "--python", VPY] if host_pip() else [VPY, "-m", "pip"])
    cmd += ["install", "--disable-pip-version-check", "--no-compile", "--only-binary", ":all:", "--upgrade"]
    # An antivirus may hold a fresh file for a moment ("Access is denied"), a download may break:
    # try again, writing over whatever the failed attempt left.
    for extra in ([], ["--ignore-installed"], ["--ignore-installed"]):
        if subprocess.run(cmd + extra + list(pkgs)).returncode == 0:
            return
        say("that did not work, trying again")
        time.sleep(5)
    die("pip could not install: %s. Check the internet connection and run install.py again." % " ".join(pkgs))

def find_node():
    node = shutil.which("node")
    if node:
        v = out([node, "--version"]).lstrip("v").split(".")[0]
        if v.isdigit() and int(v) >= 18:
            return node
    say("Node.js 18+ not found, downloading a private copy")
    pip("nodejs-wheel-binaries")
    node = out([VPY, "-c", "import nodejs_wheel,os;d=os.path.dirname(nodejs_wheel.__file__);"
                "print(os.path.join(d,'node.exe') if os.name=='nt' else os.path.join(d,'bin','node'))"])
    if not out([node, "--version"]):
        die("the private Node.js does not run. Install Node.js 18+ from nodejs.org and rerun.")
    return node

def install_ws():
    target = os.path.join(RELAY, "node_modules", "ws")
    pkg = os.path.join(target, "package.json")
    try:
        if "ws-%s.tgz" % read_json(pkg).get("version") in WS_URL:
            return
    except (OSError, ValueError):
        pass                                # missing or damaged: install it
    tls = ssl.create_default_context()
    # python.org builds for macOS come without root certificates; edge-tts brings certifi
    tls.load_verify_locations(out([VPY, "-c", "import certifi;print(certifi.where())"]))
    try:
        with urllib.request.urlopen(WS_URL, timeout=60, context=tls) as r:
            data = r.read()
    except OSError as e:
        die("cannot download %s (%s)" % (WS_URL, e))
    if base64.b64encode(hashlib.sha512(data).digest()).decode() != WS_SHA512:
        die("the downloaded ws package does not match its known hash")
    with tarfile.open(fileobj=io.BytesIO(data)) as t:
        # package.json last: it is what marks the copy as complete
        for m in sorted(t.getmembers(), key=lambda m: m.name == "package/package.json"):
            if m.isfile() and m.name.startswith("package/") and ".." not in m.name:
                path = os.path.join(target, *m.name.split("/")[1:])
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "wb") as f:
                    f.write(t.extractfile(m).read())

CERT_CODE = """
import sys, datetime, ipaddress
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes, serialization as s
from cryptography.hazmat.primitives.asymmetric import ec
k = ec.generate_private_key(ec.SECP256R1())
n = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'claudio-relay')])
now = datetime.datetime.now(datetime.timezone.utc)
c = (x509.CertificateBuilder().subject_name(n).issuer_name(n).public_key(k.public_key())
     .serial_number(x509.random_serial_number())
     .not_valid_before(now - datetime.timedelta(days=1)).not_valid_after(now + datetime.timedelta(days=3650))
     .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]), False)
     .add_extension(x509.BasicConstraints(ca=True, path_length=None), True)
     .sign(k, hashes.SHA256()))
open(sys.argv[1], 'wb').write(k.private_bytes(s.Encoding.PEM, s.PrivateFormat.PKCS8, s.NoEncryption()))
open(sys.argv[2], 'wb').write(c.public_bytes(s.Encoding.PEM))
"""

def pin_of(pem_path):
    with open(pem_path) as f:
        return hashlib.sha256(ssl.PEM_cert_to_DER_cert(f.read())).hexdigest()

def tailscale_ip():
    exe = shutil.which("tailscale")
    for p in (r"C:\Program Files\Tailscale\tailscale.exe",
              "/Applications/Tailscale.app/Contents/MacOS/Tailscale"):
        if not exe and os.path.exists(p):
            exe = p
    ip = out([exe, "ip", "-4"]).splitlines() if exe else []
    return ip[0] if ip else ""

def lan_ip():
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("192.0.2.1", 9))     # no packet is sent, this only picks the interface
            return s.getsockname()[0]
        except OSError:
            die("this computer is not connected to a network")

def port_busy(port):
    try:
        socket.create_connection(("127.0.0.1", port), timeout=1.5).close()
        return True
    except OSError:
        return False

def status(cfg, pem=None):
    tls = ssl.create_default_context(cafile=None if pem else os.path.join(BRIDGE, cfg["cacert"]), cadata=pem)
    with urllib.request.urlopen("%s/status?token=%s" % (cfg["url"], cfg["token"]), timeout=8, context=tls) as r:
        return json.load(r)

def stop_relay():
    """Stops the relay relay_up.py started, found by its path: relay.pid can be cut short by a crash or a full disk."""
    pid_file = os.path.join(RELAY, "relay.pid")
    if not os.path.exists(pid_file):
        return True
    if WIN:
        rows = out(["powershell", "-NoProfile", "-Command",
                    "$ErrorActionPreference='Stop';[Console]::OutputEncoding=[Text.Encoding]::UTF8;Get-CimInstance Win32_Process -Filter \"Name='node.exe'\" | "
                    "ForEach-Object { '{0} {1}' -f $_.ProcessId, $_.CommandLine }; 'end'"], 30)
    else:
        rows = out(["ps", "-axww", "-o", "pid=,command="])
    if not rows:        # the list itself failed, an empty one still has a line
        print("Could not list the running programs: the relay may still be running.")
        return False
    for row in rows.splitlines():
        pid, _, cmd = row.strip().partition(" ")
        program, path, _ = cmd.partition(os.path.join(RELAY, "relay.js"))
        if path and re.search(r'node(js)?(\.exe)?"?\s+"?$', program, re.I):   # the program itself, not an argument of another one
            try:
                os.kill(int(pid), signal.SIGTERM)
            except PermissionError:
                print("The relay belongs to another user: it is still running.")
                return False
            except OSError:     # it has just exited by itself
                pass
            time.sleep(1)
    os.remove(pid_file)
    return True

def hold_relay():
    """Stops the relay; the marker keeps armed listeners and hooks from starting it again."""
    open(os.path.join(RELAY, "stopped"), "w").close()
    return stop_relay()

def release_relay():
    marker = os.path.join(RELAY, "stopped")
    if os.path.exists(marker):
        os.remove(marker)

def start_relay():
    r = subprocess.run([VPY, "-c", "import sys;sys.path.insert(0,sys.argv[1]);import relay_up;"
                        "sys.exit(0 if relay_up.ensure() else 1)", VOICE])
    if r.returncode:
        die("the relay did not start. See %s" % os.path.join(RELAY, "relay.err"))

# ── phone page ───────────────────────────────────────────────────────────────
PAGE = """<!doctype html><meta charset=utf-8><title>Claudio Code: phone setup</title>
<style>body{font:17px/1.5 system-ui;max-width:860px;margin:40px auto;padding:0 20px;color:#222;background:#fff}
.r{display:flex;gap:48px;flex-wrap:wrap}.c{width:360px}svg{width:300px;height:300px}
code{background:#eee;padding:2px 5px;word-break:break-all}</style>
<h1>Two scans and you can talk</h1><div class=r>
<div class=c><h2>1. Get the app</h2>%(apk)s<p>Scan with the phone camera, download the APK, install it.</p></div>
<div class=c><h2>2. Connect it</h2>%(setup)s<p>Scan with the phone camera, open the link in Claudio Code, confirm.</p></div></div>
<p><b>%(net)s</b></p>
<p>Camera does not open the second link? Send this line to the phone, copy it and tap
"paste from clipboard" in the app:<br><code>%(line)s</code></p>
<p>Then restart Claude Code, type <code>/voice-bridge</code> in a session and talk.</p>
<p>Keep this page private: it contains your access token.</p>"""
QR_CODE = ("import segno,sys,io;b=io.BytesIO();segno.make(sys.argv[1],error='m').save("
           "b,kind='svg',xmldecl=False,scale=1,omitsize=True);sys.stdout.write(b.getvalue().decode())")

def phone_page(url, token, pin, net, browser):
    link = "claudio://setup?url=%s&token=%s&pin=%s" % (url, token, pin)
    svg = lambda s: out([VPY, "-c", QR_CODE, s], 30)
    page = os.path.join(VOICE, "phone-setup.html")
    write(page, PAGE % dict(apk=svg(APK), setup=svg(link), net=net, line="%s|%s|%s" % (url, token, pin)))
    if browser:
        webbrowser.open("file:///" + urllib.parse.quote(page.replace("\\", "/").lstrip("/"), safe="/:"))
    return page

# ── commands ─────────────────────────────────────────────────────────────────
def uninstall():
    old = load_settings()
    save_settings(old, with_hooks(old, False))
    stopped = hold_relay() if os.path.isdir(RELAY) else True
    shutil.rmtree(SKILL, ignore_errors=True)
    print("Hooks and skill removed%s. Restart Claude Code." % (", relay stopped" if stopped else ""))
    print("Settings, token and logs are left in %s: delete that folder if you do not need them." % VOICE)

def check(wait=0):
    cfg_path = os.path.join(BRIDGE, "config.json")
    if not os.path.exists(cfg_path):
        die("not installed yet: run install.py first")
    cfg = read_json(cfg_path)
    if cfg.get("local"):
        start_relay()
    end = time.time() + wait
    while True:
        try:
            phones = status(cfg)["phones"]
        except (OSError, ValueError) as e:
            die("the relay does not answer: %s" % e)
        if phones:
            print("OK: the phone is connected.")
            return True
        if time.time() >= end:
            break
        time.sleep(2)
    print("The relay works, but the phone is not connected yet.")
    if cfg.get("local"):
        print("  - Is the phone on the same Wi-Fi (or signed in to the same Tailscale)?")
        if WIN:
            print("  - Did Windows ask about Node.js? Allow it, public networks too. If you missed the\n"
                  "    question, run in PowerShell as administrator:\n"
                  "    New-NetFirewallRule -DisplayName 'Claudio relay' -Direction Inbound -Action Allow "
                  "-Protocol TCP -LocalPort %s" % cfg["url"].rsplit(":", 1)[1])
    print("  - After fixing it: python install.py --check")
    return False

def install(a):
    if sys.version_info < (3, 9):
        die("Python 3.9 or newer is needed")
    if WIN and not (shutil.which("bash") or os.path.exists(r"C:\Program Files\Git\bin\bash.exe")):
        die("Git for Windows is needed (Claude Code runs hooks with it): winget install Git.Git")
    load_settings()                         # stop here if it is broken, before touching anything
    old = {}
    cfg_path = os.path.join(BRIDGE, "config.json")
    if os.path.exists(cfg_path):
        try:
            old = read_json(cfg_path)
        except ValueError:
            die("%s is not valid JSON. Fix or delete it." % cfg_path)
    remote = bool(a.server) or (bool(old) and not old.get("local") and not a.local)

    for d in (RELAY, BRIDGE, SKILL):
        os.makedirs(d, exist_ok=True)
    make_venv()
    say("downloading the voice engine (about 50 MB, may take a few minutes)")
    pip("edge-tts", "imageio-ffmpeg", "segno", *(() if remote else ("cryptography",)))
    ffmpeg = out([VPY, "-c", "import imageio_ffmpeg as f;print(f.get_ffmpeg_exe())"], 60)
    if not ffmpeg:
        die("ffmpeg is not available for this system")

    cfg = {"cacert": "cert.pem", "voice": a.voice or old.get("voice") or "en-US-EmmaMultilingualNeural", "ffmpeg": ffmpeg}
    cert = os.path.join(BRIDGE, "cert.pem")
    if a.server:
        try:
            url, token, pin = [x.strip() for x in a.server.split("|")]
            u = urllib.parse.urlparse(url)
            assert u.scheme == "https" and u.hostname and token and pin
        except (ValueError, AssertionError):
            die('--server needs the line install-relay.sh printed: "https://IP:PORT|TOKEN|PIN"')
        try:
            pem = ssl.get_server_certificate((u.hostname, u.port or 443), timeout=10)
        except (OSError, TypeError) as e:
            die("cannot reach %s (%s). Is the port open in the server's firewall?" % (url, e))
        if hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem)).hexdigest() != pin.lower():
            die("the certificate at %s does not match the PIN: wrong line, or not your server" % url)
        cfg.update(url=url.rstrip("/"), token=token)
        try:                        # before anything is written: a failed switch keeps the old setup
            status(cfg, pem)
        except (OSError, ValueError) as e:
            die("the server refused the connection: %s. Nothing was changed." % e)
        write(cert, pem)
        net = "The relay runs on your server: it works from any network."
    elif remote:
        cfg.update({k: v for k, v in old.items() if k not in ("ffmpeg",) and not (k == "voice" and a.voice)})
        url, token = cfg["url"], cfg["token"]
        pin = pin_of(os.path.join(BRIDGE, cfg["cacert"]))
        net = "The relay runs on your server: it works from any network."
    else:
        node = find_node()
        say("setting up the relay on this computer")
        install_ws()
        key, crt = os.path.join(RELAY, "key.pem"), os.path.join(RELAY, "cert.pem")
        rc_path = os.path.join(RELAY, "config.json")
        rc = read_json(rc_path) if os.path.exists(rc_path) else {}
        if not (os.path.exists(key) and os.path.exists(crt)):
            if subprocess.run([VPY, "-c", CERT_CODE, key, crt]).returncode:
                die("could not create the certificate")
        ts = "" if (a.lan or a.address) else tailscale_ip()
        ip = a.address or ts or lan_ip()
        try:
            ipaddress.IPv4Address(ip)
        except ValueError:
            die("--address needs an IPv4 address")
        if not hold_relay():
            release_relay()
            die("the old relay could not be stopped. Stop its node program, delete %s and run this again" % os.path.join(RELAY, "relay.pid"))
        port = a.port or rc.get("port") or 8443
        if not a.port and not rc.get("port"):
            while port_busy(port):
                port += 1
        for _ in range(10):         # the phone knows this port: never change it silently
            if not port_busy(port):
                break
            time.sleep(1)
        else:
            release_relay()
            die("port %d is taken by another program; choose another one with --port" % port)
        rc.update(token=rc.get("token") or secrets.token_urlsafe(24), port=port,
                  tlsKey="key.pem", tlsCert="cert.pem", keepAudio=rc.get("keepAudio", 100))
        write(rc_path, json.dumps(rc, indent=2) + "\n")
        shutil.copy2(os.path.join(SRC, "server", "relay.js"), RELAY)
        shutil.copy2(crt, cert)
        url, token, pin = "https://%s:%d" % (ip, port), rc["token"], pin_of(crt)
        cfg.update(url="https://127.0.0.1:%d" % port, token=token, local=True, node=node)
        net = ("The phone must be signed in to the same Tailscale account; then it works anywhere."
               if ts else "The phone must be on the same Wi-Fi as this computer. "
               "To use it outside: install Tailscale (free) on both and run install.py again.")
    write(cfg_path, json.dumps(cfg, indent=2) + "\n")

    for name in ("readback.py", "relay_up.py", "listen.py"):
        shutil.copy2(os.path.join(SRC, "desktop", name), VOICE)
    with open(os.path.join(SRC, "desktop", "skill", "voice-bridge", "SKILL.md"), encoding="utf-8") as f:
        skill = f.read()
    write(os.path.join(SKILL, "SKILL.md"), skill
          .replace("{{PYTHON}}", VPY.replace("\\", "/")).replace("{{VOICE}}", VOICE.replace("\\", "/")))
    open(os.path.join(VOICE, "ON"), "a").close()

    if cfg.get("local"):
        release_relay()
        start_relay()
    else:
        stop_relay()                # a relay left from an install without a server
    try:
        status(cfg)
    except (OSError, ValueError) as e:
        die("the relay does not answer: %s" % e)
    settings = load_settings()      # again: Claude Code may have changed it during the download
    save_settings(settings, with_hooks(settings, True))     # last: hooks appear only if all works
    say("relay answers, hooks and skill are in place")

    page = phone_page(url, token, pin, net, not a.no_browser)
    print("\nNow the phone: scan the two QR codes on this page (it opens in your browser)\n  %s\n%s" % (page, net))
    print("Then restart Claude Code, type /voice-bridge in a session and talk.\n")
    if sys.stdin.isatty() and not a.no_browser:
        print("Waiting up to 5 minutes for the phone (Ctrl-C to skip)...", flush=True)
        try:
            check(300)
        except KeyboardInterrupt:
            pass

def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--server")
    p.add_argument("--local", action="store_true", help="switch from a server back to this computer")
    p.add_argument("--lan", action="store_true")
    p.add_argument("--address")
    p.add_argument("--port", type=int)
    p.add_argument("--voice")
    p.add_argument("--no-browser", action="store_true")
    p.add_argument("--check", action="store_true")
    p.add_argument("--uninstall", action="store_true")
    a = p.parse_args()
    os.umask(0o077)                 # the token and the key are for this user only
    sys.stdout.reconfigure(errors="replace")
    if a.uninstall:
        uninstall()
    elif a.check:
        sys.exit(0 if check() else 1)
    else:
        install(a)

if __name__ == "__main__":
    main()
