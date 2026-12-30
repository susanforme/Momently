"""Run manually with the configured interpreter and -I -B. No Epic account is needed."""
import io
import json
import os
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
from unittest.mock import patch
from urllib.parse import urlsplit


def check():
    os.environ["QT_QPA_PLATFORM"] = "offscreen"
    from legendary.utils import webview_login
    from requests import Response
    from requests.adapters import HTTPAdapter

    source = Path(__file__).resolve().parents[2] / "desktopMain/resources/app/momently/data/providers/epic_sign_in.py"
    invoke = runpy.run_path(str(source))["run"]
    assert webview_login.webview_available
    account = "a" * 32
    seen = []
    status = 200

    def local_reply(adapter, request, **options):
        parsed = urlsplit(request.url)
        assert parsed.scheme == "https" and options["verify"] is True
        seen.append((request.method, parsed.path))
        response = Response()
        response.status_code = 200
        response.url = request.url
        response.request = request
        if parsed.path.endswith("/oauth/token"):
            assert request.method == "POST"
            body = {"account_id": account, "access_token": "fixture", "refresh_token": "never-forward"}
        elif parsed.path == "/library/api/public/items":
            body = {"records": [{"namespace": "pc", "catalogItemId": "id", "appName": "app"},
                                {"namespace": "ue", "catalogItemId": "ue", "appName": "editor"},
                                {"namespace": "pc", "catalogItemId": "dlc", "appName": "extra",
                                 "metadata": {"mainGameItem": {}, "categories": [], "title": "DLC"}}],
                    "responseMetadata": {}}
        elif parsed.path == f"/library/api/public/playtime/account/{account}/all":
            assert parsed.hostname == "library-service.live.use1a.on.epicgames.com"
            response.status_code = status
            body = [{"artifactId": "app", "totalTime": 617.3, "unknown": "never-forward"}]
        elif parsed.path.endswith("/pc/bulk/items"):
            body = {"id": {"title": "Library title", "other": "never-forward"}}
        else:
            raise AssertionError("Unexpected API")
        response._content = json.dumps(body).encode()
        response._content_consumed = True
        return response

    def local_login(callback_code, user_agent):
        assert user_agent
        return callback_code("simulated")

    # Intercept the HTTP adapter underneath Legendary. No session or request can reach Epic.
    with patch.object(HTTPAdapter, "send", local_reply), patch.object(webview_login, "do_webview_login", local_login):
        output = io.BytesIO()
        assert invoke(output) == 0
        assert [method for method, _ in seen] == ["POST", "GET", "GET", "GET"]
        assert json.loads(output.getvalue()) == {
            "accountId": account,
            "games": [{"namespace": "pc", "catalogItemId": "id", "artifactId": "app", "title": "Library title"}],
            "playtime": [{"artifactId": "app", "totalTime": 617}],
        }
        for status, expected in [(429, 5), (403, 4), (302, 4)]:
            output = io.BytesIO()
            assert invoke(output) == expected and not output.getvalue()
        with patch.object(webview_login, "do_webview_login", lambda **kwargs: None):
            assert invoke(io.BytesIO()) == 3
    print("Legendary compatibility check passed using simulated login and responses.")


if __name__ == "__main__":
    with TemporaryDirectory() as temp:
        os.environ.update(HOME=temp, USERPROFILE=temp, XDG_CONFIG_HOME=temp, LEGENDARY_CONFIG_PATH=temp)
        check()
