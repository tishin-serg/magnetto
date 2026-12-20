import json
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
from urllib.parse import parse_qs, urlsplit

from mcp import Client

from server import MagnettoApi, build_mcp


JOB = "34a4c1fd-4baf-416e-a407-0ab1fd80ec37"
REQUEST = "79ab47a6-4b08-4930-8489-f17bbb81b692"


class ShortcutApiFixture(BaseHTTPRequestHandler):
    def do_GET(self):
        parsed = urlsplit(self.path)
        if parsed.path == f"/api/v1/downloads/{JOB}":
            self.reply(200, {"status": "FINISHED", "links": ["https://example.test/temporary"]})
        elif parsed.path == "/api/v1/media/home" and parse_qs(parsed.query) == {"q": ["Film"], "limit": ["15"]}:
            self.reply(200, [{"mediaId": "test_media_file1", "name": "Film.mkv"}])
        elif parsed.path == "/api/v1/media/home/test_media_file1/link":
            self.reply(200, {"url": "http://100.64.0.1:8085/Film.mkv"})
        else:
            self.reply(404, {})

    def do_POST(self):
        if self.path == "/api/v1/downloads":
            self.reply(202, {"jobId": JOB})
        elif self.path == "/api/v1/torrents/search":
            self.reply(410, {})
        else:
            self.reply(404, {})

    def reply(self, status, payload):
        content = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        self.server.requests.append((self.command, self.path, self.headers.get("Idempotency-Key"),
                                     json.loads(content) if content else None))
        if self.headers.get("Authorization") != "Bearer fixture-token":
            status, payload = 401, {}
        encoded = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)

    def log_message(self, *args):
        pass


class MagnettoMcpTest(unittest.IsolatedAsyncioTestCase):
    @classmethod
    def setUpClass(cls):
        cls.api = ThreadingHTTPServer(("127.0.0.1", 0), ShortcutApiFixture)
        cls.api.requests = []
        cls.worker = Thread(target=cls.api.serve_forever, daemon=True)
        cls.worker.start()
        cls.url = f"http://127.0.0.1:{cls.api.server_port}/api/v1"

    @classmethod
    def tearDownClass(cls):
        cls.api.shutdown()
        cls.api.server_close()
        cls.worker.join()

    def setUp(self):
        self.api.requests.clear()

    async def test_mcp_calls_the_shared_download_and_library_api(self):
        async with Client(build_mcp(MagnettoApi(self.url, "fixture-token"))) as client:
            tools = {tool.name: tool for tool in (await client.list_tools()).tools}
            self.assertEqual(len(tools), 11)
            self.assertTrue(tools["search_library"].annotations.read_only_hint)
            self.assertFalse(tools["start_download"].annotations.read_only_hint)

            library = await client.call_tool("search_library", {"library": "home", "query": "Film"})
            self.assertEqual(library.structured_content["items"][0]["name"], "Film.mkv")
            link = await client.call_tool("get_media_link", {"library": "home", "media_id": "test_media_file1"})
            self.assertEqual(link.structured_content["url"], "http://100.64.0.1:8085/Film.mkv")

            start = await client.call_tool("start_download", {
                "movie_id": "movie-1", "release_id": "release-1", "destination": "HOME_LIBRARY", "request_id": REQUEST,
            })
            self.assertEqual(start.structured_content["jobId"], JOB)
            method, route, request_id, body = self.api.requests[-1]
            self.assertEqual((method, route, request_id), ("POST", "/api/v1/downloads", REQUEST))
            self.assertEqual(body["torrentSelectionId"], "release-1")
            self.assertEqual(body["deliveryTarget"], "HOME_LIBRARY")
            self.assertFalse(body["automatic"])

            status = await client.call_tool("download_status", {"job_id": JOB})
            self.assertNotIn("links", status.structured_content)
            rejected = await client.call_tool("pause_download", {"job_id": JOB})
            self.assertTrue(rejected.is_error)
            self.assertEqual(self.api.requests[-1][0], "GET")

    async def test_reports_expired_selection_and_bad_credentials(self):
        async with Client(build_mcp(MagnettoApi(self.url, "fixture-token"))) as client:
            expired = await client.call_tool("search_releases", {"movie_id": "expired"})
            self.assertTrue(expired.is_error)
            self.assertIn("expired", expired.content[0].text)

        async with Client(build_mcp(MagnettoApi(self.url, "wrong-token"))) as client:
            denied = await client.call_tool("download_status", {"job_id": JOB})
            self.assertTrue(denied.is_error)
            self.assertNotIn("wrong-token", denied.content[0].text)

    def test_rejects_nonlocal_plaintext_api(self):
        with self.assertRaises(ValueError):
            MagnettoApi("http://example.test/api/v1", "fixture-token")
