import re
from dataclasses import dataclass, field

SUPPORTED_MINECRAFT = ("26.2", "26.3")
MIN_JAVA = 25
MAX_PROBLEMS = 6

LOG_PREFIX = re.compile(r"^\[[^\]]*\] \[[^\]]*\](?: \([^)]*\))?: ")
LOADING_GAME = re.compile(r"Loading Minecraft (\S+) with Fabric Loader (\S+)")
LOADING_MODS = re.compile(r"Loading (\d+) mods:")
FIELDS = {
    "minecraft": [re.compile(r"^\s*Minecraft Version: (\S+)")],
    "loader": [re.compile(r"^\s*fabricloader: Fabric Loader (\S+)")],
    "gsm": [re.compile(r"^\s+- gsm (\S+)$"), re.compile(r"^\s*gsm: Generic SkyBlock Mod (\S+)")],
    "java": [re.compile(r"^\s+- java (\S+)$"), re.compile(r"^\s*Java Version: (\d[\w.+-]*)")],
}
EXCEPTION = re.compile(r"^(?:[a-z][\w$]*\.)+[A-Z][\w$]*(?:Exception|Error|Throwable)(?::\s.*)?$")
CAUSED_BY = re.compile(r"^Caused by: (.+)$")
GSM_FRAME = re.compile(r"^\s+at dev\.gsm\.")
FABRIC_FIX = re.compile(r"^\s+- ((?:Install|Replace|Remove|Update) .+)$")
FABRIC_MISSING = re.compile(r"^\s+- (Mod '.+' \(.+\) .+(?:which is missing|is incompatible).*)$")
MIXIN_FAILED = re.compile(r"Mixin apply for mod (\S+) failed (\S+)")


@dataclass
class Report:
    minecraft: str | None = None
    loader: str | None = None
    gsm: str | None = None
    java: str | None = None
    mod_count: int | None = None
    error: str | None = None
    cause: str | None = None
    gsm_in_trace: bool = False
    problems: list[str] = field(default_factory=list)

    @property
    def recognised(self) -> bool:
        return self.minecraft is not None or self.gsm is not None or self.error is not None

    def add_problem(self, text: str) -> None:
        if text not in self.problems and len(self.problems) < MAX_PROBLEMS:
            self.problems.append(text)


def analyze(text: str) -> Report:
    report = Report()
    for raw_line in text.splitlines():
        line = LOG_PREFIX.sub("", raw_line)
        read_versions(report, line)
        read_failure(report, line)
    check_environment(report)
    return report


def read_versions(report: Report, line: str) -> None:
    if match := LOADING_GAME.search(line):
        report.minecraft = report.minecraft or match.group(1)
        report.loader = report.loader or match.group(2)
    if report.mod_count is None and (match := LOADING_MODS.search(line)):
        report.mod_count = int(match.group(1))
    for name, patterns in FIELDS.items():
        if getattr(report, name) is not None:
            continue
        for pattern in patterns:
            if match := pattern.search(line):
                setattr(report, name, match.group(1))
                break


def read_failure(report: Report, line: str) -> None:
    stripped = line.strip()
    if report.error is None and EXCEPTION.match(stripped):
        report.error = stripped
    if match := CAUSED_BY.match(stripped):
        report.cause = match.group(1)
    if GSM_FRAME.match(line):
        report.gsm_in_trace = True
    if match := FABRIC_FIX.match(line) or FABRIC_MISSING.match(line):
        report.add_problem(match.group(1).rstrip("!"))
    if match := MIXIN_FAILED.search(line):
        report.add_problem(f"mixin `{match.group(2)}` from {match.group(1)} failed to apply")
    if "UnsatisfiedLinkError" in line and "skija" in line.lower():
        report.add_problem("the ui native lib failed to load, delete `.minecraft/gsm/natives` and restart")


def check_environment(report: Report) -> None:
    if report.java is not None:
        major = re.match(r"\d+", report.java)
        if major and int(major.group()) < MIN_JAVA:
            report.add_problem(f"java {report.java} is too old, gsm needs java {MIN_JAVA} or newer")
    if report.gsm is not None and report.minecraft is not None and report.minecraft not in SUPPORTED_MINECRAFT:
        report.add_problem(f"gsm doesnt support minecraft {report.minecraft}")
