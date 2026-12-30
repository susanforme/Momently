"""One interactive Epic session using the user's isolated Legendary installation."""
import inspect
import json
import logging
import math
import os
import re
import sys
from concurrent.futures import ThreadPoolExecutor


LIBRARY = "https://library-service.live.use1a.on.epicgames.com/library/api/public"
LIMIT = 16 * 1024 * 1024


class Busy(Exception):
    pass


def check_response(response, **kwargs):
    if response.status_code in (429, 503):
        raise Busy()
    if 300 <= response.status_code < 400 or int(response.headers.get("Content-Length", 0)) > LIMIT:
        raise ValueError()


def games(client):
    # Legendary indexes games by appName. Ignore private sandboxes and Unreal assets.
    records = client.get_library_items()
    if not isinstance(records, list) or len(records) > 100_000:
        raise ValueError()
    items = {}
    for row in records:
        app = row.get("appName")
        namespace = row.get("namespace")
        item = row.get("catalogItemId")
        if not isinstance(app, str) or not app or app == "1" or namespace == "ue" or row.get("sandboxType") == "PRIVATE":
            continue
        if not all(isinstance(key, str) and key not in (".", "..") and re.fullmatch(r"[a-zA-Z0-9_.-]{1,160}", key)
                   for key in (namespace, item)):
            continue
        items[namespace, item, app] = row.get("metadata")

    def game(key):
        namespace, item, app = key
        info = items[key]
        if not isinstance(info, dict) or not info.get("title") or "categories" not in info:
            info = client.get_game_info(namespace, item)
        if not info or "mainGameItem" in info or any(c.get("path") == "mods" for c in info.get("categories", [])):
            return None
        title = info.get("title")
        if not isinstance(title, str) or not title.strip():
            return None
        return {"namespace": namespace, "catalogItemId": item, "artifactId": app, "title": title}

    result = []
    keys = list(items)
    with ThreadPoolExecutor(max_workers=4) as pool:
        for start in range(0, len(keys), 4):
            result.extend(entry for entry in pool.map(game, keys[start:start + 4]) if entry)
    return result


def read_account(client):
    account = client.user["account_id"]
    if not re.fullmatch(r"[a-fA-F0-9]{32}", account):
        raise ValueError()
    response = client.session.get(f"{LIBRARY}/playtime/account/{account}/all", timeout=20, allow_redirects=False)
    response.raise_for_status()
    rows = response.json()
    if not isinstance(rows, list) or len(rows) > 100_000:
        raise ValueError()
    totals = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        artifact, seconds = row.get("artifactId"), row.get("totalTime")
        if isinstance(artifact, str) and type(seconds) in (int, float) and math.isfinite(seconds) and seconds >= 0:
            totals.append({"artifactId": artifact, "totalTime": int(seconds)})
    return {"accountId": account, "games": games(client), "playtime": totals}


def run(output):
    try:
        if sys.version_info < (3, 10):
            return 2
        from legendary.api.egs import EPCAPI
        from legendary.utils.webview_login import do_webview_login, webview_available
        if not webview_available:
            return 2
        import webview
        if inspect.signature(webview.start).parameters["private_mode"].default is not True:
            return 2
    except Exception:
        return 2

    # The API client holds the session in memory. Never instantiate LegendaryCore:
    # its normal sign-in persists a user profile and can reuse an existing session.
    client = EPCAPI(timeout=20)
    client.session.trust_env = False
    client.session.max_redirects = 0
    client.session.hooks["response"].append(check_response)
    attempted = False

    def authorize(code):
        nonlocal attempted
        if attempted or not code:
            return False
        attempted = True
        client.start_session(exchange_token=code)
        return True

    try:
        if not do_webview_login(callback_code=authorize, user_agent=client._store_user_agent):
            return 4 if attempted else 3
        data = json.dumps(read_account(client), ensure_ascii=False, allow_nan=False).encode("utf-8")
        if len(data) > LIMIT:
            return 4
        output.write(data)
        return 0
    except Busy:
        return 5
    except Exception:
        return 4
    finally:
        client.session.close()


if __name__ == "__main__":
    # Keep even native webview diagnostics off the result channel.
    logging.disable(logging.CRITICAL)
    with os.fdopen(os.dup(1), "wb") as result:
        with open(os.devnull, "wb") as sink:
            os.dup2(sink.fileno(), 1)
        sys.exit(run(result))
