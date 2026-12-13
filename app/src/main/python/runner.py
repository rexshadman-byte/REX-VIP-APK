import ctypes
import os
import queue
import re
import glob as _glob
import runpy
import shutil
import subprocess
import sys
import threading
import time
import traceback

_thread = None
_writer = None
_stdin_q = queue.Queue()
_state_lock = threading.Lock()
_log_lock = threading.Lock()
_MAX_LOG = 2_000_000


class StopRequested(BaseException):
    """Stop বাটন চাপলে script-এর ভেতরে এটা raise হয়।"""


class _LogWriter:
    encoding = "utf-8"

    def __init__(self, path, append=False):
        self._path = path
        self._f = open(path, "a" if append else "w", encoding="utf-8", errors="replace")
        self._n = 0

    def clear(self):
        with _log_lock:
            try:
                self._f.close()
                self._f = open(self._path, "w", encoding="utf-8", errors="replace")
                self._n = 0
            except Exception:
                pass

    def write(self, text):
        if not text:
            return 0
        full = len(text)
        # os.system("clear") বা print("\033[2J") / print("\033c") — স্ক্রিন মুছে দেয়
        for seq in ("\x1b[3J", "\x1b[2J", "\x1bc"):
            if seq in text:
                self.clear()
                text = text.rsplit(seq, 1)[1]
        if not text:
            return full
        with _log_lock:
            try:
                if self._n > _MAX_LOG:
                    self._f.close()
                    self._f = open(self._path, "w", encoding="utf-8", errors="replace")
                    self._f.write("[REX] old log trimmed\n")
                    self._n = 0
                self._f.write(text)
                self._f.flush()
                self._n += len(text)
            except Exception:
                pass
        return full

    def flush(self):
        pass

    def isatty(self):
        return True   # rich/colorama/termcolor ইত্যাদি রঙ চালু করে

    def close(self):
        try:
            self._f.close()
        except Exception:
            pass


class _StdinReader:
    """অ্যাপের কিবোর্ড/ইনপুট বক্স থেকে আসা লাইন script-এর input() / sys.stdin-এ পৌঁছে দেয়।"""

    encoding = "utf-8"
    errors = "replace"

    def readline(self, size=-1):
        while True:
            try:
                return _stdin_q.get(timeout=0.2)
            except queue.Empty:
                continue  # টাইমআউটের ফাঁকে Stop সিগন্যাল ঢুকতে পারে

    def read(self, size=-1):
        return self.readline()

    def readlines(self, hint=-1):
        return [self.readline()]

    def __iter__(self):
        return self

    def __next__(self):
        return self.readline()

    def isatty(self):
        return False

    def flush(self):
        pass

    def close(self):
        pass


_PIP_RE = re.compile(r"^(?:python3?\s+-m\s+)?pip3?\s+install\s+(.+)$")
_files_dir = None


def _patched_system(cmd):
    """os.system: clear/cls স্ক্রিন মোছে, pip install নিজস্ব ইনস্টলারে যায়, বাকি কমান্ডের আউটপুট টার্মিনালে দেখায়।"""
    c = str(cmd).strip()
    pm = _PIP_RE.match(c)
    if pm:
        try:
            import rex_pip
            args = [a for a in pm.group(1).split() if not a.startswith("-")]
            return 0 if rex_pip.install_many(args, _files_dir, print) else 1
        except Exception as exc:
            print("[REX] pip failed:", exc)
            return 1
    if c in ("clear", "cls", "reset", "tput clear"):
        w = _writer
        if w is not None:
            w.clear()
        return 0
    try:
        r = subprocess.run(
            cmd, shell=True, stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        w = _writer
        if w is not None and r.stdout:
            w.write(r.stdout.decode("utf-8", "replace"))
        return r.returncode
    except Exception as exc:
        print("[REX] command failed:", exc)
        return 1


# ---------------------------------------------------------------------------
# রিসোর্স খোঁজার ফলব্যাক: script যে ফাইল/ফোল্ডার relative path-এ চায় সেটা নিজের ফোল্ডারে না পেলে
# প্রজেক্টের অন্য সাবফোল্ডারে, আগে চলে যাওয়া স্লটগুলোর ফোল্ডারে আর REX_DATA_DIR-এ খুঁজে দেয়।
# শুধু পড়া (read) আর exists/isfile/isdir/listdir-এর বেলায় কাজ করে; লেখা কখনো সরানো হয় না।
# ---------------------------------------------------------------------------
import builtins

_roots = []
_bases = []
_miss = {}
_orig_open = builtins.open
_orig_exists = os.path.exists
_orig_isfile = os.path.isfile
_orig_isdir = os.path.isdir
_orig_listdir = os.listdir
_orig_glob = _glob.glob
_SKIP_DIRS = ("site-packages", "__pycache__")


def _find(rel, kind):
    rel = rel.replace("\\", "/")
    while rel.startswith("./"):
        rel = rel[2:]
    rel = rel.strip("/")
    if not rel or rel.startswith(".."):
        return None
    key = (rel, kind)
    now = time.time()
    t = _miss.get(key)
    if t is not None and now - t < 2.0:
        return None
    roots = list(_roots)
    for root in roots:
        cand = os.path.join(root, rel)
        ok = _orig_isdir(cand) if kind == "dir" else (
            _orig_isfile(cand) if kind == "file" else _orig_exists(cand))
        if ok:
            return cand
    base = rel.rsplit("/", 1)[-1]
    suffix = "/" + rel
    first = None
    for root in roots:
        for dp, dns, fns in os.walk(root):
            dns[:] = [d for d in dns if d not in _SKIP_DIRS]
            names = dns if kind == "dir" else (fns if kind == "file" else fns + dns)
            if base in names:
                cand = os.path.join(dp, base)
                if cand.replace("\\", "/").endswith(suffix):
                    return cand
                if first is None:
                    first = cand
    if first is None:
        _miss[key] = now
        if len(_miss) > 500:
            _miss.clear()
    return first


def _remap_abs(path):
    """পুরো পথ (absolute) দিয়ে অন্য জিপের/স্লটের ফোল্ডারের ফাইল চাইলে, সেই ফাইল কোথায় আছে খুঁজে দেয়।"""
    try:
        p = os.path.abspath(path)
        for base in list(_bases):
            if p == base or p.startswith(base + os.sep):
                rel = os.path.relpath(p, base)
                if rel and rel != ".":
                    return rel
    except Exception:
        pass
    return None


def _resolve_missing(path, kind):
    if not isinstance(path, str) or not path or _orig_exists(path):
        return None
    if os.path.isabs(path):
        rel = _remap_abs(path)
        return _find(rel, kind) if rel else None
    return _find(path, kind)


def _wrap_path(orig, kind):
    def f(path=".", *a, **k):
        try:
            alt = _resolve_missing(path, kind)
            if alt:
                path = alt
        except Exception:
            pass
        return orig(path, *a, **k)
    return f


def _open_fallback(file, mode="r", *a, **k):
    try:
        if isinstance(file, str) and file and isinstance(mode, str) and not any(c in mode for c in "wax+"):
            alt = _resolve_missing(file, "file")
            if alt:
                file = alt
    except Exception:
        pass
    return _orig_open(file, mode, *a, **k)


_orig_os_gts = os.get_terminal_size
_orig_sh_gts = shutil.get_terminal_size


def _term_size():
    """অ্যাপের টার্মিনালের আসল কলাম/সারি (অ্যাপ লিখে রাখে) — banner/মেনু ঠিক মাঝখানে বসাতে লাগে।"""
    cols, rows = 60, 30
    try:
        with _orig_open(os.path.join(_files_dir, "rex_term.txt"), encoding="utf-8") as f:
            a, b = f.read().split()
            cols, rows = max(20, int(a)), max(5, int(b))
    except Exception:
        pass
    return cols, rows


def _os_gts(fd=1):
    c, r = _term_size()
    return os.terminal_size((c, r))


def _sh_gts(fallback=(80, 24)):
    c, r = _term_size()
    return os.terminal_size((c, r))


def _glob_fallback(pathname, *a, **k):
    r = _orig_glob(pathname, *a, **k)
    try:
        if (not r and isinstance(pathname, str) and pathname and not os.path.isabs(pathname)
                and "root_dir" not in k):
            for root in list(_roots):
                r = _orig_glob(os.path.join(root, pathname), *a, **k)
                if r:
                    break
    except Exception:
        pass
    return r


def _install_fallbacks():
    os.get_terminal_size = _os_gts
    shutil.get_terminal_size = _sh_gts
    _glob.glob = _glob_fallback
    builtins.open = _open_fallback
    os.path.exists = _wrap_path(_orig_exists, "any")
    os.path.isfile = _wrap_path(_orig_isfile, "file")
    os.path.isdir = _wrap_path(_orig_isdir, "dir")
    os.listdir = _wrap_path(_orig_listdir, "dir")


def _remove_fallbacks():
    os.get_terminal_size = _orig_os_gts
    shutil.get_terminal_size = _orig_sh_gts
    _glob.glob = _orig_glob
    builtins.open = _orig_open
    os.path.exists = _orig_exists
    os.path.isfile = _orig_isfile
    os.path.isdir = _orig_isdir
    os.listdir = _orig_listdir
    _miss.clear()


def _py_dirs(root):
    out = []
    try:
        for dp, dns, fns in os.walk(root):
            dns[:] = [d for d in dns if d not in _SKIP_DIRS]
            if any(f.endswith(".py") for f in fns):
                out.append(dp)
    except Exception:
        pass
    return out


def _link_tree(src, dst, made, depth=0):
    """জিপের সব ফাইল শেয়ার্ড কাজের ফোল্ডারে দেখা যায় এমনভাবে বসায়: ফোল্ডার আসল ফোল্ডার, ফাইল symlink।
    ফলে os.listdir('.'), os.walk, pathlib, glob — সবই জিপের সব ফাইল দেখে। script-এর নিজের বানানো
    ফাইল কখনো ঢাকা পড়ে না, আর নতুন ফাইল সরাসরি শেয়ার্ড ফোল্ডারেই তৈরি হয়।"""
    try:
        names = _orig_listdir(src)
    except OSError:
        return
    for n in names:
        if n in _SKIP_DIRS or n.endswith(".pyc"):
            continue
        sp = os.path.join(src, n)
        dp = os.path.join(dst, n)
        try:
            if os.path.isdir(sp):
                if depth >= 8:
                    continue
                if not os.path.lexists(dp):
                    os.mkdir(dp)
                    made.append(dp)
                if os.path.isdir(dp) and not os.path.islink(dp):
                    _link_tree(sp, dp, made, depth + 1)
            elif not os.path.lexists(dp):
                os.symlink(sp, dp)
                made.append(dp)
        except OSError:
            pass


def _unlink_all(made):
    for d in reversed(made):
        try:
            if os.path.islink(d):
                os.unlink(d)
            elif os.path.isdir(d):
                os.rmdir(d)      # শুধু ফাঁকা হলে মোছে; ভেতরে বানানো ফাইল থাকলে থেকে যায়
        except OSError:
            pass


def _sweep(root, data_dir, shipped_path):
    """script যদি নিজের স্লট-ফোল্ডারে ফাইল বানিয়ে থাকে (যেমন __file__-এর পাশে), সেগুলো একই
    শেয়ার্ড ফোল্ডারে (REX_DATA_DIR) তুলে আনে — যাতে পরের স্লট/পরের রান সব ফাইল এক জায়গায় পায়।
    Admin-এর দেওয়া ফাইল (shipped তালিকায় আছে) আর .py ফাইল ছোঁয়া হয় না।"""
    try:
        if not shipped_path or not os.path.isfile(shipped_path) or not root or not os.path.isdir(root):
            return
        with open(shipped_path, encoding="utf-8") as f:
            shipped = set(l.strip() for l in f.read().splitlines() if l.strip())
        for dp, dns, fns in os.walk(root):
            dns[:] = [d for d in dns if d not in _SKIP_DIRS]
            for fn in fns:
                full = os.path.join(dp, fn)
                rel = os.path.relpath(full, root).replace(os.sep, "/")
                if rel in shipped or fn.endswith((".py", ".pyc")):
                    continue
                dest = os.path.join(data_dir, rel)
                os.makedirs(os.path.dirname(dest), exist_ok=True)
                shutil.move(full, dest)
    except Exception:
        pass


# ---------------------------------------------------------------------------
# চালানো
# ---------------------------------------------------------------------------
_abort = False        # Stop চাপলে true — পুরো চেইন থামে
_cur_id = 0           # প্রতিটা script-এর আলাদা নম্বর (killer যেন পরের script-কে না মারে)
_in_script = False
_chain_label = ""


def _run(script_path, files_dir, root=None, prev_roots=(), append=False, banner="", shipped=None):
    global _writer, _files_dir, _cur_id, _in_script
    _files_dir = files_dir
    _cur_id += 1
    log_path = os.path.join(files_dir, "python_output.log")
    stop_flag = os.path.join(files_dir, "stop.flag")
    data_dir = os.path.join(files_dir, "data")
    script_dir = os.path.dirname(os.path.abspath(script_path))
    root = os.path.abspath(root) if root else script_dir
    prev_roots = [os.path.abspath(p) for p in prev_roots if p and os.path.isdir(p)]

    writer = _LogWriter(log_path, append=append)
    _writer = writer
    while not _stdin_q.empty():
        try:
            _stdin_q.get_nowait()
        except queue.Empty:
            break
    old_out, old_err, old_in = sys.stdout, sys.stderr, sys.stdin
    sys.stdout = writer
    sys.stderr = writer
    sys.stdin = _StdinReader()
    old_system = os.system
    os.system = _patched_system
    added_paths = []
    linked = []
    try:
        os.makedirs(data_dir, exist_ok=True)
        try:
            os.remove(stop_flag)
        except OSError:
            pass
        # script চাইলে এগুলো ব্যবহার করতে পারে:
        #   REX_DATA_DIR    -> আপডেটেও মুছে যায় না এমন ফোল্ডার (সব স্লটের জন্য একই)
        #   REX_STOP_FLAG   -> Stop চাপলে এই ফাইল তৈরি হয়
        #   REX_PROJECT_DIR -> এই স্লটের প্রজেক্টের রুট ফোল্ডার
        #   REX_PREV_DIRS   -> আগের স্লটগুলোর ফোল্ডার (নতুন আগে), ':' দিয়ে আলাদা
        os.environ["REX_DATA_DIR"] = data_dir
        os.environ["REX_STOP_FLAG"] = stop_flag
        os.environ["REX_PROJECT_DIR"] = root
        os.environ["REX_PREV_DIRS"] = os.pathsep.join(prev_roots)
        os.environ["HOME"] = data_dir
        os.environ["TERM"] = "xterm-256color"
        os.environ["COLORTERM"] = "truecolor"
        os.environ["FORCE_COLOR"] = "1"
        os.environ["CLICOLOR_FORCE"] = "1"
        os.environ.pop("NO_COLOR", None)
        try:
            _c, _r = _term_size()
            os.environ["COLUMNS"] = str(_c)
            os.environ["LINES"] = str(_r)
        except Exception:
            pass

        # import-এর পথ: নিজের ফোল্ডার, প্রজেক্ট রুট, .py থাকা সব সাবফোল্ডার, তারপর আগের স্লটগুলো
        wanted = [script_dir, root] + _py_dirs(root)
        for p in prev_roots:
            wanted.append(p)
            wanted.extend(_py_dirs(p))
        first = True
        for p in wanted:
            if p in sys.path:
                continue
            if first or p in (script_dir, root):
                sys.path.insert(0, p)
            else:
                sys.path.append(p)
            added_paths.append(p)
            first = False
        if script_dir not in added_paths and script_dir not in sys.path:
            sys.path.insert(0, script_dir)
            added_paths.append(script_dir)

        # জিপের সব ফাইল কাজের ফোল্ডারে দেখা যাবে (script-এর ফোল্ডার আগে, তারপর প্রজেক্ট রুট)
        for src in dict.fromkeys([script_dir, root] + prev_roots):
            _link_tree(src, data_dir, linked)

        # রিসোর্স খোঁজার ফলব্যাক
        _bases[:] = [script_dir, root] + prev_roots + [data_dir]
        _roots[:] = []
        for p in [script_dir, root] + prev_roots + [data_dir]:
            if p not in _roots and os.path.isdir(p):
                _roots.append(p)
        _install_fallbacks()

        # সব স্লট একই ফোল্ডারে চলে: যা বানাবে সব REX_DATA_DIR-এ থাকবে, পরের স্লট সরাসরি নাম দিয়ে পাবে।
        # Admin-এর দেওয়া ফাইল (ছবি/json ইত্যাদি) নিজের ফোল্ডারে না পেলে নিচের ফলব্যাক খুঁজে দেয়।
        try:
            os.chdir(data_dir)
        except OSError:
            pass
        # pip দিয়ে বসানো প্যাকেজের ফোল্ডার + requirements.txt থাকলে অটো ইনস্টল
        try:
            import rex_pip
            rex_pip.add_to_path(files_dir)
            rex_pip.install_requirements(script_dir, files_dir, print)
        except Exception as exc:
            print("[REX] pip setup skipped:", exc)
        if banner:
            print(banner)
        print("[REX] Started:", os.path.basename(script_path))
        _in_script = True
        runpy.run_path(script_path, run_name="__main__")
        _in_script = False
        print("[REX] Script finished.")
    except StopRequested:
        _in_script = False
        print("[REX] Script stopped.")
    except SystemExit as exc:
        _in_script = False
        print("[REX] Script exited:", exc)
    except BaseException:
        _in_script = False
        traceback.print_exc()
    finally:
        _in_script = False
        _remove_fallbacks()
        _unlink_all(linked)   # লিঙ্কগুলো সরাও (ফাইল নিজে মোছে না), এরপর নতুন বানানো ফাইল sweep হয়
        # নতুন ভার্সন চালালে পুরনো cached module যেন না থাকে
        try:
            dirs = [script_dir, root] + prev_roots
            for name, mod in list(sys.modules.items()):
                f = getattr(mod, "__file__", None)
                if f:
                    af = os.path.abspath(f)
                    if any(af.startswith(d + os.sep) for d in dirs) and "site-packages" not in af:
                        sys.modules.pop(name, None)
            for p in added_paths:
                if p in sys.path:
                    sys.path.remove(p)
        except Exception:
            pass
        os.system = old_system
        _sweep(root, data_dir, shipped)
        sys.stdout, sys.stderr, sys.stdin = old_out, old_err, old_in
        _writer = None
        writer.close()


def _state(files_dir, running, label=""):
    """UI যেন Python-কে না ডেকেই জানতে পারে script চলছে কি না (GIL আটকে ল্যাগ হতো)।"""
    p = os.path.join(files_dir, "rex_state.txt")
    try:
        if running:
            with _orig_open(p, "w", encoding="utf-8") as f:
                f.write(label or "-")
        elif os.path.exists(p):
            os.remove(p)
    except Exception:
        pass


def _chain(items, files_dir):
    """একটার পর একটা script চালায়। একটা শেষ হলে (বা End চাপলে) পরেরটা নিজে শুরু হয়।"""
    global _chain_label
    done_roots = []
    total = len(items)
    _state(files_dir, True)
    try:
        for i, it in enumerate(items):
            if _abort:
                break
            try:
                _chain_label = ("%d/%d  %s" % (i + 1, total, it.get("label", ""))) if total > 1 else ""
                _state(files_dir, True, _chain_label)
                # প্রতিটা নতুন script পরিষ্কার স্ক্রিনে শুরু হয় — আগেরটার লেখা পুরো মুছে যায়, মেনু একদম উপরে
                others = [o for o in (it.get("others") or []) if o and o not in done_roots]
                _run(it["entry"], files_dir, it.get("root"), list(done_roots) + others,
                     append=False, banner="", shipped=it.get("shipped"))
            except BaseException:
                pass
            if it.get("root"):
                done_roots.insert(0, it["root"])
            if _abort:
                break
            time.sleep(0.3)
    finally:
        _chain_label = ""
        _state(files_dir, False)


def start_chain(items_json, files_dir):
    """items_json = [{"entry": "...", "root": "...", "label": "..."}, ...] (চালানোর ক্রমে)"""
    global _thread, _abort
    import json
    items = json.loads(items_json)
    if not items:
        return False
    with _state_lock:
        if _thread is not None and _thread.is_alive():
            return False
        _abort = False
        _state(files_dir, True)
        t = threading.Thread(target=_chain, args=(items, files_dir), name="rex-script", daemon=True)
        _thread = t
        t.start()
        return True


def start(script_path, files_dir, root=None, shipped=None):
    import json
    return start_chain(json.dumps([{"entry": script_path, "root": root, "shipped": shipped,
                                    "label": os.path.basename(script_path)}]), files_dir)


def chain_status():
    return _chain_label


def clear_log():
    """Clear Log বাটন: script চলা অবস্থায়ও টার্মিনাল ফাঁকা করে দেয়।"""
    w = _writer
    if w is not None:
        w.clear()
        return True
    return False


def send_input(text):
    """কিবোর্ডে টাইপ করা লাইন script-এ পাঠায় (এবং টার্মিনালে দেখায়)। চলমান না থাকলে False।"""
    if not is_running():
        return False
    line = str(text).replace("\r", "")
    _stdin_q.put(line + "\n")
    w = _writer
    if w is not None:
        w.write(line + "\n")
    return True


def is_running():
    t = _thread
    return bool(t is not None and t.is_alive())


def _killer(t, rid):
    # শুধু এই নম্বরের script-কে মারে; পরের script শুরু হয়ে গেলে থেমে যায়
    for _ in range(40):
        if not t.is_alive() or _cur_id != rid:
            return
        if _in_script:
            try:
                ctypes.pythonapi.PyThreadState_SetAsyncExc(
                    ctypes.c_ulong(t.ident), ctypes.py_object(StopRequested)
                )
            except Exception:
                return
        time.sleep(0.5)


def _kill_current(files_dir):
    t = _thread
    if t is None or not t.is_alive():
        return False
    if files_dir:
        try:
            with open(os.path.join(files_dir, "stop.flag"), "w") as f:
                f.write("stop")
        except Exception:
            pass
    threading.Thread(target=_killer, args=(t, _cur_id), daemon=True).start()
    return True


def stop(files_dir=None):
    """Stop: চলমান script আর বাকি সব (চেইনের পরেরগুলো) থামায়।"""
    global _abort
    _abort = True
    return _kill_current(files_dir)


def skip_current(files_dir=None):
    """End: শুধু এখনকার script শেষ করে, চেইনে পরেরটা থাকলে সেটা চালু হয়।"""
    return _kill_current(files_dir)
