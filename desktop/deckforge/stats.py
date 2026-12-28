"""PC readings without admin rights: nvidia-smi for the GPU, psutil for CPU and RAM."""

from __future__ import annotations

import subprocess
import sys

QUERY = "utilization.gpu,temperature.gpu,memory.used,memory.total"


def parse_gpu(line: str) -> dict:
    """One line such as "2, 48, 2035, 16303". Anything unreadable becomes None."""
    parts = [p.strip() for p in line.split(",")]
    values = []
    for i in range(4):
        try:
            values.append(float(parts[i]))
        except (IndexError, ValueError):
            values.append(None)
    gpu, temp, used, total = values
    return {"gpu": gpu, "gpuTemp": temp,
            "vramUsed": None if used is None else round(used / 1024, 1),
            "vramTotal": None if total is None else round(total / 1024, 1)}


def _nvidia_smi() -> str:
    flags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
    done = subprocess.run(["nvidia-smi", f"--query-gpu={QUERY}", "--format=csv,noheader,nounits"],
                          capture_output=True, text=True, timeout=3, creationflags=flags, check=True)
    return done.stdout.splitlines()[0]


class Stats:
    def __init__(self, gpu_line=_nvidia_smi) -> None:
        self._gpu_line = gpu_line

    def read(self) -> dict:
        import psutil

        memory = psutil.virtual_memory()
        try:
            gpu = parse_gpu(self._gpu_line())
        except Exception:  # no driver tool, or it hung: show dashes, keep CPU and RAM
            gpu = parse_gpu("")
        return {"cpu": psutil.cpu_percent(), "ramUsed": round((memory.total - memory.available) / 2**30, 1),
                "ramTotal": round(memory.total / 2**30, 1), **gpu}


class DemoStats:
    def read(self) -> dict:
        return {"cpu": 12.0, "ramUsed": 11.8, "ramTotal": 31.9, **parse_gpu("2, 48, 2035, 16303")}
