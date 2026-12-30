"""Check that both Compose locales expose the same strings and argument types."""
from pathlib import Path
import re
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources"
ARGUMENT = re.compile(r"%(?:[1-9][0-9]*\$)?[sd]")


def strings(directory):
    result = {}
    for file in sorted(directory.glob("*.xml")):
        for node in ElementTree.parse(file).findall("string"):
            name = node.attrib["name"]
            text = "".join(node.itertext()).strip()
            if name in result or not text:
                raise ValueError(f"{file}: duplicate or empty string {name}")
            # Indexed arguments can appear in a different order in a translation.
            result[name] = sorted(ARGUMENT.findall(text.replace("%%", "")))
    if not result:
        raise ValueError(f"No strings in {directory}")
    return result


def check(root):
    base, zh = strings(root / "values"), strings(root / "values-zh")
    differences = sorted(name for name in base.keys() | zh.keys() if base.get(name) != zh.get(name))
    if differences:
        raise ValueError("Missing translation or mismatched arguments: " + ", ".join(differences))
    print(f"Verified {len(base)} English and Chinese string pairs")


if __name__ == "__main__":
    check(ROOT)
    check(ROOT.parents[1] / "desktopMain/composeResources")
