"""Límite de pared para el grupo de procesos de integración en Linux."""
import os
from pathlib import Path
import signal
import subprocess
import sys
import time

results = Path(os.environ["QA_RESULTS"])
diagnostics = results / "diagnostico"
start = time.monotonic()
child = subprocess.Popen(["bash", sys.argv[1], "--supervisado"], start_new_session=True)
cancelled = 0


def cancel(signum, frame):
    global cancelled
    cancelled = 128 + signum


def send(sig):
    try:
        os.killpg(child.pid, sig)
    except ProcessLookupError:
        pass


def snapshot(elapsed):
    # No incluir JVM de otros jobs del runner.
    commands = []
    for entry in Path("/proc").glob("[0-9]*"):
        try:
            if os.getpgid(int(entry.name)) != child.pid or entry.joinpath("comm").read_text().strip() != "java":
                continue
            with (diagnostics / f"hilos-{elapsed}-{entry.name}.txt").open("w") as out:
                commands.append(subprocess.Popen(
                    ["timeout", "-k", "1s", "4s", "jcmd", entry.name, "Thread.print"],
                    stdout=out, stderr=subprocess.STDOUT))
        except OSError:
            continue
    for command in commands:
        command.wait()


signal.signal(signal.SIGTERM, cancel)
signal.signal(signal.SIGINT, cancel)
deadlines = iter([75, 165, 255, 315, 395, 440])
next_dump = next(deadlines)
try:
    while child.poll() is None:
        elapsed = time.monotonic() - start
        if cancelled or elapsed >= 450:
            send(signal.SIGTERM)
            try:
                child.wait(timeout=12)
            except subprocess.TimeoutExpired:
                pass
            break
        if elapsed >= next_dump:
            snapshot(int(elapsed))
            next_dump = next(deadlines, float("inf"))
        else:
            time.sleep(0.25)
finally:
    send(signal.SIGKILL)
    raw = child.wait(timeout=3)
    elapsed = time.monotonic() - start
    code = cancelled or (124 if elapsed >= 450 else raw if raw >= 0 else 128 - raw)
    with (results / "ejecucion.txt").open("a") as log:
        print(f"codigo_proceso={raw}\ncodigo_wrapper={code}\ntotal_s={elapsed:.3f}", file=log)
    (results / "efimero.jar").unlink(missing_ok=True)
sys.exit(code)
