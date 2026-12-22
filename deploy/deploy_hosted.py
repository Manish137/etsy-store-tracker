#!/usr/bin/env python3
"""Deploy/refresh the hosted Tracky mobile page via the Hostinger API.

Pattern (proven Dec 21, 2026): the Docker compose `content` field is capped
at 8192 chars, so the page + data ride gzip+base64 in the project's
`environment` field instead; the compose itself stays ~1 KB. The container
decodes them into /srv and Caddy serves them behind Traefik (HTTPS +
basic-auth middleware). Same call refreshes the daily data — the cron just
rewrites hosted/data.json and runs this script.

Auth material comes from data/.auth-htpasswd (never printed).
Usage: python3 deploy_hosted.py
"""
import base64
import gzip
import json
import os
import sys
import urllib.request

sys.path.insert(0, "/opt/muse/skills/custom-connector-setup/bin")
from dynamic_credentials import add_surrogate_to_request, read_json_response

BASE = "https://developers.hostinger.com"
HOSTS = ["developers.hostinger.com", "api.hostinger.com"]
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
HERE = os.path.dirname(os.path.abspath(__file__))


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        raise RuntimeError("redirect refused")


def post(path, body):
    data = json.dumps(body).encode()
    req = urllib.request.Request(BASE + path, data=data, method="POST")
    req.add_header("User-Agent", UA)
    req.add_header("Accept", "application/json")
    req.add_header("Content-Type", "application/json")
    add_surrogate_to_request(req, "custom.hostinger", allowed_hosts=HOSTS)
    opener = urllib.request.build_opener(NoRedirect())
    try:
        with opener.open(req, timeout=60) as r:
            return r.status, read_json_response(r)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")[:2000]


def gz64(path):
    with open(path, "rb") as f:
        return base64.b64encode(gzip.compress(f.read(), 9)).decode()


def main():
    with open(os.path.join(HERE, "data", ".auth-htpasswd")) as f:
        users = f.read().strip().replace("$", "$$")
    env = {"PAGE_GZ": gz64(os.path.join(HERE, "hosted", "index.html")),
           "DATA_GZ": gz64(os.path.join(HERE, "hosted", "data.json"))}
    write = ("echo $$PAGE_GZ | base64 -d | gunzip -c > /srv/index.html && "
             "echo $$DATA_GZ | base64 -d | gunzip -c > /srv/data.json")
    # NOTE: the APK cannot ride in env — the environment field is also capped
    # at 8192 chars (proven Dec 21, 2026). The APK is delivered as a chat
    # attachment + a Muse storage download link instead.
    env_block = "\n".join(f"      - {k}=${{{k}}}" for k in env)
    compose = f"""services:
  web:
    image: caddy:2-alpine
    restart: unless-stopped
    command: sh -c "mkdir -p /srv && {write} && caddy file-server --root /srv --listen :80"
    environment:
{env_block}
    networks:
      - rootnet
    labels:
      - "traefik.enable=true"
      - "traefik.docker.network=root_default"
      - "traefik.http.routers.etsytracker.rule=Host(`track.stillambitious.shop`)"
      - "traefik.http.routers.etsytracker.tls=true"
      - "traefik.http.routers.etsytracker.entrypoints=web,websecure"
      - "traefik.http.routers.etsytracker.tls.certresolver=mytlschallenge"
      - "traefik.http.services.etsytracker.loadbalancer.server.port=80"
      - "traefik.http.middlewares.etsytracker-auth.basicauth.users={users}"
      - "traefik.http.routers.etsytracker.middlewares=etsytracker-auth"
networks:
  rootnet:
    external: true
    name: root_default
"""
    envstr = "".join(f"{k}={v}\n" for k, v in env.items())
    print(f"content chars: {len(compose)}, env chars: {len(envstr)}")
    status, payload = post("/api/vps/v1/virtual-machines/844088/docker",
                           {"project_name": "etsy-tracker", "content": compose,
                            "environment": envstr})
    print("HTTP", status)
    print(json.dumps(payload, indent=2) if not isinstance(payload, str) else payload)
    return 0 if status == 200 else 1


if __name__ == "__main__":
    sys.exit(main())
