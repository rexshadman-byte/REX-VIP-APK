"""
REX pip — অ্যাপের ভেতরে প্যাকেজ ইনস্টল (Android-এ আসল pip চলে না, তাই নিজস্ব ইনস্টলার)।

কী পারে:
  - PyPI থেকে pure-Python প্যাকেজ (…-none-any.whl) নামিয়ে বসায়, dependency সহ
  - Chaquopy-র নিজস্ব index থেকে Android-এর জন্য বানানো native প্যাকেজ (numpy ইত্যাদি) চেষ্টা করে
  - যেগুলো আগে থেকেই APK-তে আছে (requests, pycryptodome ...) সেগুলো বাদ দেয়

Script-এর ভেতর থেকে:
    import rex_pip
    rex_pip.install("requests flask")
অথবা os.system("pip install requests") — সেটাও কাজ করে।
"""
import importlib
import importlib.metadata as md
import io
import json
import os
import re
import sys
import urllib.request
import zipfile

_CHAQUO = "https://chaquo.com/pypi-13.1"
_TIMEOUT = 60


def site_dir(files_dir=None):
    if files_dir is None:
        files_dir = os.path.dirname(os.environ.get("REX_DATA_DIR", "")) or "."
    d = os.path.join(files_dir, "data", "site-packages")
    os.makedirs(d, exist_ok=True)
    return d


def add_to_path(files_dir=None):
    d = site_dir(files_dir)
    if d not in sys.path:
        sys.path.append(d)
    return d


def _norm(name):
    return re.sub(r"[-_.]+", "-", name).lower()


def _get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "REX-App-pip"})
    with urllib.request.urlopen(req, timeout=_TIMEOUT) as r:
        return r.read()


def _installed(name):
    try:
        md.version(name)
        return True
    except Exception:
        return False


def _abi_tag():
    m = (os.uname().machine or "").lower()
    if "aarch64" in m or "arm64" in m:
        return "arm64_v8a"
    if "arm" in m:
        return "armeabi_v7a"
    if "x86_64" in m:
        return "x86_64"
    return "x86"


def _pure_wheel(files):
    for f in files:
        fn = f.get("filename", "")
        if fn.endswith("-none-any.whl") and not f.get("yanked"):
            return f["url"], fn
    return None


def _chaquo_wheel(name):
    """Chaquopy-র index থেকে এই ফোনের ABI-র জন্য সবচেয়ে নতুন cp311 wheel।"""
    try:
        html = _get("%s/%s/" % (_CHAQUO, _norm(name))).decode("utf-8", "replace")
    except Exception:
        return None
    abi = _abi_tag()
    best = None
    for href in re.findall(r'href="([^"#]+\.whl)', html):
        fn = href.split("/")[-1]
        if "cp311-cp311-android_" in fn and fn.endswith("_%s.whl" % abi):
            best = href  # তালিকা সাধারণত পুরনো→নতুন, শেষটাই নেব
    if not best:
        return None
    url = best if best.startswith("http") else "%s/%s/%s" % (_CHAQUO, _norm(name), best)
    return url, url.split("/")[-1]


def _find_wheel(name, version, log):
    """(url, filename, requires_dist) — না পেলে (None, None, [])"""
    api = "https://pypi.org/pypi/%s/%sjson" % (_norm(name) + "/", (version + "/") if version else "")
    deps, wheel = [], None
    try:
        data = json.loads(_get(api).decode("utf-8"))
        deps = data.get("info", {}).get("requires_dist") or []
        wheel = _pure_wheel(data.get("urls", []))
    except Exception as exc:
        log("  PyPI থেকে তথ্য আনা যায়নি: %s" % exc)
    if wheel is None:
        wheel = _chaquo_wheel(name)
        if wheel:
            log("  Android native wheel পাওয়া গেছে")
    if wheel is None:
        return None, None, deps
    return wheel[0], wheel[1], deps


def _dep_names(requires):
    out = []
    for r in requires:
        spec, _, marker = r.partition(";")
        m = marker.lower()
        if "extra" in m:
            continue
        if any(k in m for k in ('"win32"', "'win32'", "windows", "darwin", "python_version < \"3", "python_version<\"3")):
            continue
        mm = re.match(r"\s*([A-Za-z0-9][A-Za-z0-9._-]*)", spec)
        if mm:
            out.append(mm.group(1))
    return out


def _install_one(spec, files_dir, log, seen):
    mm = re.match(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)\s*(?:(?:==|===)\s*([A-Za-z0-9.!+_-]+))?", spec)
    if not mm:
        log("✘ বুঝতে পারিনি: %s" % spec)
        return False
    name, ver = mm.group(1), mm.group(2)
    key = _norm(name)
    if key in seen:
        return True
    seen.add(key)
    target = add_to_path(files_dir)
    if _installed(name):
        log("✔ %s আগে থেকেই আছে" % name)
        return True
    log("⬇ %s%s ..." % (name, ("==" + ver) if ver else ""))
    url, fname, deps = _find_wheel(name, ver, log)
    if not url:
        log("✘ %s: ফোনে চলার মতো wheel পাওয়া যায়নি (C-extension ভিত্তিক প্যাকেজ Android-এ নাও চলতে পারে)" % name)
        return False
    try:
        blob = _get(url)
        with zipfile.ZipFile(io.BytesIO(blob)) as z:
            root = os.path.realpath(target)
            for info in z.infolist():
                dest = os.path.realpath(os.path.join(target, info.filename))
                if dest != root and not dest.startswith(root + os.sep):
                    raise ValueError("unsafe path in wheel")
            z.extractall(target)
    except Exception as exc:
        log("✘ %s ইনস্টল হয়নি: %s" % (name, exc))
        return False
    importlib.invalidate_caches()
    log("✔ %s ইনস্টল হয়েছে (%s)" % (name, fname))
    ok = True
    for d in _dep_names(deps):
        if not _install_one(d, files_dir, log, seen):
            ok = False
    return ok


def install_many(specs, files_dir=None, log=print):
    seen = set()
    ok = True
    for s in specs:
        s = s.strip()
        if s and not s.startswith("#"):
            if not _install_one(s, files_dir, log, seen):
                ok = False
    return ok


def install(specs, files_dir=None):
    """script-এর ভেতর থেকে: rex_pip.install("requests flask")"""
    if isinstance(specs, str):
        specs = re.split(r"[\s,]+", specs.strip())
    return install_many(specs, files_dir, print)


def install_text(text, files_dir):
    """অ্যাপের Pip বাটন থেকে ডাকা হয়; পুরো log string আকারে ফেরত দেয়।"""
    lines = []
    specs = [t for t in re.split(r"[\s,]+", text.strip()) if t]
    install_many(specs, files_dir, lines.append)
    return "\n".join(lines) if lines else "কিছু করার নেই"


def install_requirements(script_dir, files_dir, log=print):
    """প্রজেক্টে requirements.txt থাকলে ঘাটতি প্যাকেজ নিজে ইনস্টল করে (Start-এর সময়)।"""
    d = os.path.abspath(script_dir)
    for _ in range(5):
        req = os.path.join(d, "requirements.txt")
        if os.path.isfile(req):
            try:
                with open(req, encoding="utf-8", errors="replace") as f:
                    specs = []
                    for line in f:
                        line = line.split("#", 1)[0].split(";", 1)[0].strip()
                        if line and not line.startswith("-"):
                            specs.append(line.replace(" ", ""))
                missing = [s for s in specs if not _installed(re.split(r"[=<>!~\[]", s, 1)[0])]
                if missing:
                    log("[REX] requirements.txt থেকে ইনস্টল হচ্ছে: %s" % ", ".join(missing))
                    install_many(missing, files_dir, log)
            except Exception as exc:
                log("[REX] requirements.txt পড়া যায়নি: %s" % exc)
            return
        if os.path.basename(d) == "current":
            return
        d = os.path.dirname(d)
