"""Report compressed APK entry sizes without unpacking the archives."""

import json
import os
import sys
from collections import Counter
from pathlib import Path
from zipfile import ZipFile


def group(name: str) -> str:
    if name.endswith(".dex"):
        return "DEX"
    if name.startswith("lib/"):
        return "Nativas"
    if name.startswith("res/") or name == "resources.arsc":
        return "Recursos"
    if name.startswith("assets/"):
        return "Assets"
    if name.startswith("META-INF/"):
        return "META-INF"
    return "Otros"


def mib(size: int) -> str:
    return f"{size / (1024 * 1024):.2f}"


def main(paths: list[str]) -> None:
    if not paths:
        raise SystemExit("Uso: apk-size-report.py archivo.apk [...]")
    groups = ("DEX", "Nativas", "Recursos", "Assets", "META-INF", "Otros")
    baseline = {}
    baseline_path = os.environ.get("APK_SIZE_BASELINE")
    if baseline_path:
        try:
            release = json.loads(Path(baseline_path).read_text(encoding="utf-8"))
            baseline = {asset["name"]: asset["size"] for asset in release.get("assets", [])}
        except (OSError, ValueError, KeyError, TypeError):
            pass
    print("## Tamaño de APK release\n")
    print("MiB comprimidos dentro del ZIP. El total incluye firma y estructura del archivo.\n")
    print("| APK | Total | Cambio vs. release anterior | " + " | ".join(groups) + " |")
    print("| --- | ---: | ---: | " + " | ".join("---:" for _ in groups) + " |")
    for raw in paths:
        path = Path(raw)
        sizes: Counter[str] = Counter()
        with ZipFile(path) as archive:
            for entry in archive.infolist():
                if not entry.is_dir():
                    sizes[group(entry.filename)] += entry.compress_size
        total = path.stat().st_size
        previous = baseline.get(path.name)
        delta = f"{(total - previous) / (1024 * 1024):+.2f} MiB" if isinstance(previous, int) else "—"
        print(f"| {path.name} | {mib(total)} | {delta} | " + " | ".join(mib(sizes[g]) for g in groups) + " |")


if __name__ == "__main__":
    main(sys.argv[1:])
