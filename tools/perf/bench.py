#!/usr/bin/env python3
import argparse
import csv
import json
import os
import queue
import re
import shutil
import signal
import socket
import statistics
import subprocess
import sys
import time
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
OUT_DIR = REPO / "build" / "perf"
RUNS_DIR = OUT_DIR / "runs"
MOD_STATE_FILE = OUT_DIR / "modstate.json"
RUNNER_PID_FILE = OUT_DIR / "runner.pid"
REPORT_FILE = OUT_DIR / "report.md"

INSTANCE = os.environ.get("GSM_BENCH_INSTANCE", "SkyBlock Enhanced 26.2")
INSTANCES_DIR = Path(
    os.environ.get("GSM_BENCH_INSTANCES_DIR", Path.home() / ".local/share/PrismLauncher/instances")
)
INSTANCE_DIR = INSTANCES_DIR / INSTANCE
MC_DIR = INSTANCE_DIR / "minecraft"
MODS_DIR = MC_DIR / "mods"
SAVES_DIR = MC_DIR / "saves"
OPTIONS_FILE = MC_DIR / "options.txt"
GAME_LOG = MC_DIR / "logs" / "latest.log"

SERVER = "mc.hypixel.net"
WORLD_SOURCE = Path(
    os.environ.get("GSM_BENCH_WORLD", REPO / "versions" / "26.2" / "run" / "saves" / "New World")
)
BENCH_WORLD = "gsm bench world"
WORLD_JOINED_MARKER = "joined the game"
WORLD_SETTLE_SECONDS = 40
WALK_OPTIONS = {"inactivityFpsLimit": '"minimized"'}
SINGLEPLAYER_OPTIONS = {**WALK_OPTIONS, "renderDistance": "12"}
CONTROL_SOCKET = "gsmbench"
MARK_KEY = "F9"
REDO_KEY = "SHIFT + F9"
SETTLE_SECONDS = 3
DEFAULT_CAPTURE_SECONDS = 30
UNLIMITED_MAX_FPS = "260"
GPU_BOUND_LOAD = 95.0
DISABLED_SUFFIX = ".disabled"

MOD_SETS = {
    "base": (),
    "others": ("skyhanni-", "skyblocker-", "odin-"),
    "gsm": ("gsm-",),
}
SINGLE_JAR_PREFIXES = ("gsm-",)
ALWAYS_OFF_PREFIXES = ("polinex",)
MANAGED_PREFIXES = ALWAYS_OFF_PREFIXES + tuple(
    prefix for prefixes in MOD_SETS.values() for prefix in prefixes
)

SINGLEPLAYER = "singleplayer"


@dataclass(frozen=True)
class Scenario:
    key: str
    instruction: str


WALK_SCENARIOS = (
    Scenario("private island", "/is and dont move"),
    Scenario("hub", "/hub and dont move"),
    Scenario("garden", "/warp garden and dont move"),
    Scenario("dwarven mines", "/warp mines and dont move"),
    Scenario("crimson isle", "/warp nether and dont move"),
    Scenario("catacombs entrance", "start a solo entrance run and stay at spawn"),
    Scenario("inventory", "/is, open your inventory and hover an item"),
    Scenario("skyblock menu", "/is, open /sbmenu and hover an item"),
)
REPORT_ROWS = (SINGLEPLAYER,) + tuple(scenario.key for scenario in WALK_SCENARIOS)


class BenchError(Exception):
    pass


def notify(message, milliseconds=6000, color="rgb(88ff88)"):
    print(message, flush=True)
    if shutil.which("hyprctl"):
        subprocess.run(
            ["hyprctl", "notify", "1", str(milliseconds), color, f"gsm bench: {message}"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=5,
        )


def hyprland_eval(code):
    if not shutil.which("hyprctl"):
        return False
    result = subprocess.run(["hyprctl", "eval", code], capture_output=True, text=True, timeout=5)
    return result.returncode == 0 and result.stdout.strip() == "ok"


def bind_keys():
    script = Path(__file__).resolve()
    marked = hyprland_eval(f'hl.bind("{MARK_KEY}", hl.dsp.exec_cmd("{sys.executable} {script} mark"))')
    redone = hyprland_eval(f'hl.bind("{REDO_KEY}", hl.dsp.exec_cmd("{sys.executable} {script} redo"))')
    if not (marked and redone):
        print(f"no hyprland keybind, run `{script} mark` from another terminal instead", flush=True)


def unbind_keys():
    hyprland_eval(f'hl.unbind("{MARK_KEY}")')
    hyprland_eval(f'hl.unbind("{REDO_KEY}")')


def managed_jars():
    jars = {}
    for path in MODS_DIR.iterdir():
        name = path.name
        enabled = name.endswith(".jar")
        if not enabled and not name.endswith(".jar" + DISABLED_SUFFIX):
            continue
        if not name.lower().startswith(MANAGED_PREFIXES):
            continue
        jar_name = name if enabled else name[: -len(DISABLED_SUFFIX)]
        if jar_name in jars:
            raise BenchError(f"{jar_name} exists both enabled and disabled in {MODS_DIR}")
        jars[jar_name] = enabled
    return jars


def set_jar_enabled(jar_name, enabled):
    enabled_path = MODS_DIR / jar_name
    disabled_path = MODS_DIR / (jar_name + DISABLED_SUFFIX)
    if enabled and disabled_path.exists():
        disabled_path.rename(enabled_path)
    if not enabled and enabled_path.exists():
        enabled_path.rename(disabled_path)


def newest_jar(jar_names):
    def modified(jar_name):
        enabled_path = MODS_DIR / jar_name
        path = enabled_path if enabled_path.exists() else MODS_DIR / (jar_name + DISABLED_SUFFIX)
        return path.stat().st_mtime

    return max(jar_names, key=modified)


def restore_mods():
    if not MOD_STATE_FILE.exists():
        return
    for jar_name, enabled in json.loads(MOD_STATE_FILE.read_text()).items():
        set_jar_enabled(jar_name, enabled)
    MOD_STATE_FILE.unlink()


def apply_mod_set(set_name):
    restore_mods()
    original = managed_jars()
    wanted_prefixes = MOD_SETS[set_name]
    for prefix in wanted_prefixes:
        if not any(jar_name.lower().startswith(prefix) for jar_name in original):
            raise BenchError(f"no {prefix}*.jar in {MODS_DIR}")
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    MOD_STATE_FILE.write_text(json.dumps(original, indent=2))
    for prefix in MANAGED_PREFIXES:
        matching = [jar_name for jar_name in original if jar_name.lower().startswith(prefix)]
        if prefix not in wanted_prefixes:
            keep = set()
        elif prefix in SINGLE_JAR_PREFIXES:
            keep = {newest_jar(matching)}
        else:
            keep = set(matching)
        for jar_name in matching:
            set_jar_enabled(jar_name, jar_name in keep)
    return sorted(path.name for path in MODS_DIR.iterdir() if path.name.endswith(".jar"))


def read_options():
    options = {}
    for line in OPTIONS_FILE.read_text().splitlines():
        key, separator, value = line.partition(":")
        if separator:
            options[key] = value
    return options


def write_option(key, value):
    lines = OPTIONS_FILE.read_text().splitlines()
    rewritten = [f"{key}:{value}" if line.startswith(key + ":") else line for line in lines]
    OPTIONS_FILE.write_text("\n".join(rewritten) + "\n")


def check_uncapped(options):
    if options.get("maxFps") != UNLIMITED_MAX_FPS:
        raise BenchError(f"max fps is {options.get('maxFps')}, set it to unlimited in video settings")
    if options.get("enableVsync") != "false":
        raise BenchError("vsync is on, turn it off in video settings")
    if options.get("preferredGraphicsBackend") != '"vulkan"':
        raise BenchError("frame capture needs the vulkan graphics backend")


def java_tool(name):
    for line in (INSTANCE_DIR / "instance.cfg").read_text().splitlines():
        if line.startswith("JavaPath="):
            tool = Path(line.partition("=")[2]).parent / name
            if tool.exists():
                return str(tool)
    return shutil.which(name)


def process_ids(matches):
    for entry in Path("/proc").iterdir():
        if not entry.name.isdigit():
            continue
        try:
            if matches(entry):
                yield int(entry.name)
        except OSError:
            continue


def is_game_process(entry):
    return (entry / "exe").resolve().name == "java" and (entry / "cwd").resolve() == MC_DIR.resolve()


def is_launcher_process(entry):
    return (entry / "comm").read_text().strip() == "prismlauncher"


def find_game_pid():
    return next(process_ids(is_game_process), None)


def is_alive(pid):
    return Path(f"/proc/{pid}/stat").exists()


def process_stat_fields(pid):
    stat = Path(f"/proc/{pid}/stat").read_text()
    return stat[stat.rindex(")") + 2 :].split()


def cpu_seconds(pid):
    fields = process_stat_fields(pid)
    return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")


def process_started_at(pid):
    boot_line = next(
        line for line in Path("/proc/stat").read_text().splitlines() if line.startswith("btime ")
    )
    ticks_since_boot = int(process_stat_fields(pid)[19])
    return int(boot_line.split()[1]) + ticks_since_boot / os.sysconf("SC_CLK_TCK")


def wait_for(description, probe, timeout_seconds, still_possible, interval=0.5):
    deadline = time.monotonic() + timeout_seconds
    while time.monotonic() < deadline:
        value = probe()
        if value is not None:
            return value
        if not still_possible():
            raise BenchError(f"gave up waiting for {description}, the game is gone")
        time.sleep(interval)
    raise BenchError(f"timed out waiting for {description}")


def hold(seconds, pid):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if not is_alive(pid):
            raise BenchError("the game closed during a capture")
        time.sleep(0.25)


class MangoHudControl:
    def __init__(self):
        self.connection = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.connection.connect("\0" + CONTROL_SOCKET)
        self.connection.settimeout(0.2)

    def set_logging(self, enabled):
        self.connection.sendall(f":logging={1 if enabled else 0};".encode())
        try:
            self.connection.recv(4096)
        except TimeoutError:
            pass

    def close(self):
        self.connection.close()


def connect_control():
    try:
        return MangoHudControl()
    except OSError:
        return None


def live_heap_mb(pid):
    jcmd = java_tool("jcmd")
    if jcmd is None:
        return None
    try:
        subprocess.run([jcmd, str(pid), "GC.run"], capture_output=True, timeout=60)
        heap_info = subprocess.run(
            [jcmd, str(pid), "GC.heap_info"], capture_output=True, text=True, timeout=60
        ).stdout
    except subprocess.TimeoutExpired:
        return None
    used = re.search(r"[Hh]eap\s.*?used (\d+)([KMG])", heap_info)
    if used is None:
        return None
    megabytes_per_unit = {"K": 1 / 1024, "M": 1, "G": 1024}
    return round(int(used.group(1)) * megabytes_per_unit[used.group(2)], 1)


@dataclass
class Session:
    pid: int
    started_at: float
    control: MangoHudControl
    run_dir: Path
    record: dict


@contextmanager
def game_session(set_name, launch_arguments, option_overrides):
    if find_game_pid() is not None:
        raise BenchError(f"{INSTANCE} is already running, close it first")
    if next(process_ids(is_launcher_process), None) is not None:
        raise BenchError("close prism launcher first, the game has to start from this script")
    options = read_options()
    check_uncapped(options)

    run_dir = RUNS_DIR / f"{set_name}-{time.strftime('%Y%m%d-%H%M%S')}"
    frames_dir = run_dir / "frames"
    frames_dir.mkdir(parents=True)
    record = {"set": set_name, "enabled_mods": apply_mod_set(set_name), "scenarios": []}
    original_options = {key: options[key] for key in option_overrides if key in options}
    for key in original_options:
        write_option(key, option_overrides[key])

    environment = dict(
        os.environ,
        MANGOHUD="1",
        MANGOHUD_CONFIG=f"control={CONTROL_SOCKET},output_folder={frames_dir},log_interval=0,no_display",
    )
    print(f"[{set_name}] starting {INSTANCE}", flush=True)
    launcher = subprocess.Popen(
        ["prismlauncher", "--launch", INSTANCE, *launch_arguments],
        env=environment,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    pid = None
    control = None
    try:
        pid = wait_for("the game process", find_game_pid, 180, lambda: launcher.poll() is None)
        started_at = process_started_at(pid)
        control = wait_for("the game window", connect_control, 300, lambda: is_alive(pid))
        yield Session(pid, started_at, control, run_dir, record)
    finally:
        if control is not None:
            control.close()
        if pid is not None:
            stop_process(pid)
        stop_process(launcher)
        restore_mods()
        for key, value in original_options.items():
            write_option(key, value)
        (run_dir / "run.json").write_text(json.dumps(record, indent=2))
        print(f"[{set_name}] {len(record['scenarios'])} captured in {run_dir}", flush=True)


def stop_process(process_or_pid):
    pid = process_or_pid if isinstance(process_or_pid, int) else process_or_pid.pid
    try:
        os.kill(pid, signal.SIGTERM)
    except ProcessLookupError:
        return
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline and is_alive(pid):
        if not isinstance(process_or_pid, int) and process_or_pid.poll() is not None:
            return
        time.sleep(0.25)


def capture(session, key, capture_seconds):
    frames_dir = session.run_dir / "frames"
    existing = set(frames_dir.glob("*.csv"))
    cpu_before = cpu_seconds(session.pid)
    started = time.monotonic()
    session.control.set_logging(True)
    hold(capture_seconds, session.pid)
    session.control.set_logging(False)
    elapsed = time.monotonic() - started
    cpu_used = cpu_seconds(session.pid) - cpu_before

    def new_frame_log():
        fresh = [
            path
            for path in set(frames_dir.glob("*.csv")) - existing
            if not path.name.endswith("_summary.csv")
        ]
        return fresh[0] if fresh else None

    raw_log = wait_for("the frame log", new_frame_log, 15, lambda: True)
    time.sleep(0.5)
    target = frames_dir / f"{key.replace(' ', '-')}.csv"
    raw_log.replace(target)
    for leftover in frames_dir.glob("*_summary.csv"):
        leftover.unlink()
    return {
        "key": key,
        "frames": target.name,
        "cpu_percent": round(100 * cpu_used / elapsed, 1),
        "heap_mb": live_heap_mb(session.pid),
    }


def world_joined_at(started_at):
    if not GAME_LOG.exists() or GAME_LOG.stat().st_mtime < started_at:
        return None
    if WORLD_JOINED_MARKER not in GAME_LOG.read_text(errors="replace"):
        return None
    return time.time()


def run_singleplayer(set_name, capture_seconds):
    if not WORLD_SOURCE.is_dir():
        raise BenchError(
            f"no world at {WORLD_SOURCE}, set GSM_BENCH_WORLD to a world folder saved by this game version"
        )
    bench_world = SAVES_DIR / BENCH_WORLD
    shutil.rmtree(bench_world, ignore_errors=True)
    shutil.copytree(WORLD_SOURCE, bench_world)
    try:
        with game_session(set_name, ["--world", BENCH_WORLD], SINGLEPLAYER_OPTIONS) as session:
            joined_at = wait_for(
                "the singleplayer world",
                lambda: world_joined_at(session.started_at),
                120,
                lambda: is_alive(session.pid),
                interval=0.1,
            )
            session.record["launch_seconds"] = round(joined_at - session.started_at, 1)
            print(f"[{set_name}] in world after {session.record['launch_seconds']}s", flush=True)
            hold(WORLD_SETTLE_SECONDS, session.pid)
            session.record["scenarios"].append(capture(session, SINGLEPLAYER, capture_seconds))
    finally:
        shutil.rmtree(bench_world, ignore_errors=True)


def interrupt(*_):
    raise KeyboardInterrupt


def prompt_for(index):
    scenario = WALK_SCENARIOS[index]
    return f"next {index + 1}/{len(WALK_SCENARIOS)}: {scenario.instruction}, then press {MARK_KEY}"


def run_walk(set_name, events, capture_seconds, join_server):
    launch_arguments = ["--server", SERVER] if join_server else []
    with game_session(set_name, launch_arguments, WALK_OPTIONS) as session:
        captured = session.record["scenarios"]
        notify(f"{set_name} ready. {prompt_for(0)}", 15000)
        while len(captured) < len(WALK_SCENARIOS):
            if not is_alive(session.pid):
                print("the game closed early, keeping what was captured", flush=True)
                break
            try:
                event = events.get(timeout=0.5)
            except queue.Empty:
                continue
            if event == "redo":
                if captured:
                    captured.pop()
                notify(f"redo. {prompt_for(len(captured))}", 8000)
                continue
            scenario = WALK_SCENARIOS[len(captured)]
            notify(f"capturing {scenario.key}, hold still", 2000, "rgb(ffcc66)")
            hold(SETTLE_SECONDS, session.pid)
            captured.append(capture(session, scenario.key, capture_seconds))
            while not events.empty():
                events.get_nowait()
            if len(captured) < len(WALK_SCENARIOS):
                notify(f"captured {scenario.key}. {prompt_for(len(captured))}", 10000)
        notify(f"{set_name} done, closing the game", 6000)


def chosen_sets(arguments):
    unknown = [set_name for set_name in arguments.sets if set_name not in MOD_SETS]
    if unknown:
        raise BenchError(f"unknown mod set {unknown[0]}, pick from {', '.join(MOD_SETS)}")
    return arguments.sets or list(MOD_SETS)


def command_auto(arguments):
    signal.signal(signal.SIGTERM, interrupt)
    set_names = chosen_sets(arguments)
    for round_index in range(arguments.rounds):
        shift = round_index % len(set_names)
        for set_name in set_names[shift:] + set_names[:shift]:
            run_singleplayer(set_name, arguments.capture_seconds)


def command_walk(arguments):
    set_names = chosen_sets(arguments)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    events = queue.Queue()
    signal.signal(signal.SIGUSR1, lambda *_: events.put("mark"))
    signal.signal(signal.SIGUSR2, lambda *_: events.put("redo"))
    signal.signal(signal.SIGTERM, interrupt)
    RUNNER_PID_FILE.write_text(str(os.getpid()))
    bind_keys()
    try:
        for set_name in set_names:
            run_walk(set_name, events, arguments.capture_seconds, not arguments.no_join)
    finally:
        unbind_keys()
        RUNNER_PID_FILE.unlink(missing_ok=True)


def signal_runner(signal_number):
    if not RUNNER_PID_FILE.exists():
        raise BenchError("no walk in progress")
    os.kill(int(RUNNER_PID_FILE.read_text()), signal_number)


def percentile(sorted_values, fraction):
    return sorted_values[min(len(sorted_values) - 1, int(len(sorted_values) * fraction))]


def frame_stats(frame_log):
    rows = list(csv.DictReader(frame_log.read_text().splitlines()[2:]))
    timestamps = [int(row["elapsed"]) for row in rows]
    frame_times = sorted(
        (later - earlier) / 1_000_000 for earlier, later in zip(timestamps, timestamps[1:])
    )
    if not frame_times:
        return {}
    return {
        "fps": 1000 * len(frame_times) / sum(frame_times),
        "low": 1000 / percentile(frame_times, 0.99),
        "worst": frame_times[-1],
        "gpu": statistics.fmean(float(row["gpu_load"]) for row in rows),
    }


def collect_results():
    launches = {set_name: [] for set_name in MOD_SETS}
    scenarios = {set_name: {} for set_name in MOD_SETS}
    for run_file in sorted(RUNS_DIR.glob("*/run.json")):
        run = json.loads(run_file.read_text())
        set_name = run["set"]
        if "launch_seconds" in run:
            launches[set_name].append(run["launch_seconds"])
        for scenario in run["scenarios"]:
            stats = frame_stats(run_file.parent / "frames" / scenario["frames"])
            stats["cpu"] = scenario["cpu_percent"]
            if scenario["heap_mb"] is not None:
                stats["heap"] = scenario["heap_mb"]
            scenarios[set_name].setdefault(scenario["key"], []).append(stats)
    return launches, scenarios


METRICS = (
    ("fps", "average fps", "{:.0f}"),
    ("low", "1% low fps", "{:.0f}"),
    ("worst", "worst frame, ms", "{:.0f}"),
    ("cpu", "cpu, % of one core", "{:.0f}"),
    ("heap", "heap in use after gc, mb", "{:.0f}"),
)


def table(title, header, rows):
    lines = [f"### {title}", "", "| " + " | ".join(header) + " |"]
    lines.append("|" + "|".join("---" if index == 0 else "---:" for index in range(len(header))) + "|")
    lines += ["| " + " | ".join(row) + " |" for row in rows]
    return "\n".join(lines)


def launch_table(launches):
    set_names = [set_name for set_name in MOD_SETS if launches[set_name]]
    if not set_names:
        return None
    row = ["median of " + "/".join(str(len(launches[set_name])) for set_name in set_names)]
    row += [f"{statistics.median(launches[set_name]):.1f}" for set_name in set_names]
    return table("launch to singleplayer world, seconds", ["runs", *set_names], [row])


def metric_table(scenarios, metric, title, number_format):
    set_names = [set_name for set_name in MOD_SETS if scenarios[set_name]]
    rows = []
    for key in REPORT_ROWS:
        cells = []
        for set_name in set_names:
            captures = scenarios[set_name].get(key, [])
            values = [stats[metric] for stats in captures if metric in stats]
            if not values:
                cells.append("")
                continue
            gpu_bound = metric in ("fps", "low") and any(
                stats.get("gpu", 0.0) >= GPU_BOUND_LOAD for stats in captures
            )
            cells.append(
                number_format.format(statistics.median(values)) + (" (gpu bound)" if gpu_bound else "")
            )
        if any(cells):
            rows.append([key, *cells])
    return table(title, ["scenario", *set_names], rows) if rows else None


def command_report(_arguments):
    launches, scenarios = collect_results()
    sections = [launch_table(launches)]
    sections += [metric_table(scenarios, *metric) for metric in METRICS]
    sections = [section for section in sections if section is not None]
    if not sections:
        raise BenchError(f"no finished runs in {RUNS_DIR}")
    report = "\n\n".join(sections) + "\n"
    REPORT_FILE.write_text(report)
    print(report)
    print(f"saved to {REPORT_FILE}")


def command_reset(_arguments):
    shutil.rmtree(RUNS_DIR, ignore_errors=True)
    REPORT_FILE.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description="launch time, fps, cpu and heap per mod set")
    commands = parser.add_subparsers(dest="command", required=True)
    sets_help = "|".join(MOD_SETS)

    auto_parser = commands.add_parser("auto", help="unattended singleplayer pass")
    auto_parser.add_argument("sets", nargs="*", metavar=sets_help)
    auto_parser.add_argument("--rounds", type=int, default=1)
    auto_parser.add_argument("--capture-seconds", type=int, default=DEFAULT_CAPTURE_SECONDS)
    auto_parser.set_defaults(handler=command_auto)

    walk_parser = commands.add_parser("walk", help=f"hypixel pass, {MARK_KEY} captures each stop")
    walk_parser.add_argument("sets", nargs="*", metavar=sets_help)
    walk_parser.add_argument("--capture-seconds", type=int, default=DEFAULT_CAPTURE_SECONDS)
    walk_parser.add_argument("--no-join", action="store_true")
    walk_parser.set_defaults(handler=command_walk)

    commands.add_parser("mark").set_defaults(handler=lambda _: signal_runner(signal.SIGUSR1))
    commands.add_parser("redo").set_defaults(handler=lambda _: signal_runner(signal.SIGUSR2))
    commands.add_parser("restore", help="put the mods folder back after a crash").set_defaults(
        handler=lambda _: restore_mods()
    )
    commands.add_parser("reset", help="delete all captured runs").set_defaults(handler=command_reset)
    commands.add_parser("report").set_defaults(handler=command_report)

    arguments = parser.parse_args()
    try:
        arguments.handler(arguments)
    except BenchError as error:
        sys.exit(f"bench: {error}")
    except KeyboardInterrupt:
        sys.exit("bench: interrupted")


if __name__ == "__main__":
    main()
