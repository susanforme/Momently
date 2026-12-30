"""Choose an available iPhone from the newest installed iOS runtime."""
import json
import re
import sys


def iphone(devices):
    choices = []
    for runtime, models in devices.items():
        version = re.fullmatch(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-(\d+(?:-\d+)*)", runtime)
        if not version:
            continue
        for model in models:
            if model.get("isAvailable") and model["name"].startswith("iPhone"):
                choices.append((tuple(map(int, version[1].split("-"))), model["udid"]))
    if not choices:
        raise RuntimeError("No available iPhone runtime on this runner")
    return max(choices)[1]


if __name__ == "__main__":
    print(iphone(json.load(sys.stdin)["devices"]))
