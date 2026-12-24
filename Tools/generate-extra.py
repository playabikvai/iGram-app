"""Generate Cherrygram's ignored Extra.kt from explicit build inputs."""

import argparse
import json
import os
from pathlib import Path
import re
import tempfile


TOOLS = Path(__file__).resolve().parent
DESTINATION = (
    TOOLS.parent
    / "TMessagesProj/src/main/java/uz/unnarsx/cherrygram/Extra.kt"
)
PLACEHOLDER = re.compile(r"@([A-Za-z0-9_]+)@")


def kotlin_string(value):
    return json.dumps(value, ensure_ascii=False).replace("$", r"\$")


def render_template(template, local_test):
    names = set(PLACEHOLDER.findall(template))
    scalar_names = {"TG_APP_ID", "TG_APP_HASH", "SMS_HASH"}
    array_names = names - scalar_names
    if local_test:
        values = {"TG_APP_ID": "1", "TG_APP_HASH": "0" * 32, "SMS_HASH": ""}
        arrays = {name: [""] for name in array_names}
    else:
        values = {name: os.environ.get(name, "") for name in scalar_names}
        if not values["TG_APP_ID"] or not values["TG_APP_HASH"]:
            raise ValueError("Set TG_APP_ID and TG_APP_HASH.")
        raw_arrays = os.environ.get("EXTRA_KT_ARRAYS", "")
        if raw_arrays:
            try:
                arrays = json.loads(raw_arrays)
            except json.JSONDecodeError:
                raise ValueError("EXTRA_KT_ARRAYS must be a JSON object.") from None
            if not isinstance(arrays, dict):
                raise ValueError("EXTRA_KT_ARRAYS must be a JSON object.")
        else:
            # The reproducible upstream branch ships these optional arrays empty.
            arrays = dict.fromkeys(array_names, [""])

    app_id = values["TG_APP_ID"]
    if not re.fullmatch(r"[1-9][0-9]{0,9}", app_id) or int(app_id) > 2147483647:
        raise ValueError("TG_APP_ID must be a positive Kotlin Int.")
    if not re.fullmatch(r"[0-9a-fA-F]{32}", values["TG_APP_HASH"]):
        raise ValueError("TG_APP_HASH must have 32 hexadecimal characters.")

    replacements = {
        "TG_APP_ID": app_id,
        "TG_APP_HASH": kotlin_string(values["TG_APP_HASH"]),
        "SMS_HASH": kotlin_string(values["SMS_HASH"]),
    }
    for name in sorted(array_names):
        parts = arrays.get(name)
        if not isinstance(parts, list) or not all(isinstance(part, str) for part in parts):
            raise ValueError(f"EXTRA_KT_ARRAYS requires a string array for {name}.")
        replacements[name] = (
            "arrayOf(" + ", ".join(map(kotlin_string, parts)) + ")"
            if parts
            else "emptyArray<String>()"
        )
    return PLACEHOLDER.sub(lambda match: replacements[match[1]], template)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local-test", action="store_true", help="Use compile-only values")
    args = parser.parse_args()
    if args.local_test and os.environ.get("GITHUB_ACTIONS") == "true":
        parser.error("--local-test is available only outside GitHub Actions.")

    try:
        source = None if args.local_test else os.environ.get("EXTRA_KT")
        if source:
            if "package uz.unnarsx.cherrygram" not in source or "object Extra" not in source:
                raise ValueError("EXTRA_KT must contain the complete Extra.kt source.")
        else:
            template = (TOOLS / "Extra.kt.template").read_text(encoding="utf-8")
            source = render_template(template, args.local_test)

        # Write privately and replace atomically so concurrent readers see a whole file.
        with tempfile.NamedTemporaryFile(
            mode="w", encoding="utf-8", dir=DESTINATION.parent, delete=False
        ) as temporary:
            path = Path(temporary.name)
            try:
                temporary.write(source.rstrip() + "\n")
                temporary.close()
                path.replace(DESTINATION)
            finally:
                path.unlink(missing_ok=True)
    except (OSError, ValueError) as error:
        parser.exit(1, f"Could not generate Extra.kt: {error}\n")


if __name__ == "__main__":
    main()
