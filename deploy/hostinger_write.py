#!/usr/bin/env python3
"""Hostinger API write helper for Tracky deploys.
Mirrors the read helper's auth: credential comes from the registered
custom.hostinger connection via the surrogate exchange — never stored here.

Usage:
  hostinger_write.py <METHOD> <path> <json-body-file>
"""
import json
import sys
import urllib.request

sys.path.insert(0, "/opt/muse/skills/custom-connector-setup/bin")
from dynamic_credentials import add_surrogate_to_request, read_json_response

BASE = "https://developers.hostinger.com"
HOSTS = ["developers.hostinger.com", "api.hostinger.com"]
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise RuntimeError("redirect refused, verify the endpoint")


def main():
    method, path, body_file = sys.argv[1], sys.argv[2], sys.argv[3]
    with open(body_file) as f:
        body = json.load(f)
    data = json.dumps(body).encode()
    request = urllib.request.Request(BASE + path, data=data, method=method)
    request.add_header("User-Agent", UA)
    request.add_header("Accept", "application/json")
    request.add_header("Content-Type", "application/json")
    add_surrogate_to_request(request, "custom.hostinger", allowed_hosts=HOSTS)
    opener = urllib.request.build_opener(NoRedirect())
    try:
        with opener.open(request, timeout=60) as response:
            payload = read_json_response(response)
            print("HTTP", response.status)
            print(json.dumps(payload, indent=2) if not isinstance(payload, str) else payload)
            return 0
    except urllib.error.HTTPError as e:
        print("HTTP", e.code)
        print(e.read().decode("utf-8", "replace")[:3000])
        return 1


if __name__ == "__main__":
    sys.exit(main())
