#!/usr/bin/env bash
# Builds the image from this checkout for the server's architecture, copies it over SSH (no
# registry), updates the compose file and restarts on the new tag (SQUIRREL_IMAGE=squirrel: the
# local image, not the published one). The previous tags stay on the server, so a
# rollback is `SQUIRREL_TAG=<old>` in ~/squirrel/.env and `docker compose up -d`.
#
#   deploy/ship.sh <ssh-host> [platform]      # platform defaults to linux/amd64 (the NUC)
#
# First time only: create ~/squirrel/.env on the server from deploy/env.example.
set -euo pipefail
cd "$(dirname "$0")/.."

host="${1:?usage: deploy/ship.sh <ssh-host> [platform]}"
platform="${2:-linux/amd64}"
if [[ -n "$(git status --porcelain)" ]]; then
	echo "ship: the working tree has uncommitted changes; commit them first" >&2
	exit 1
fi
tag="$(git rev-parse --short=12 HEAD)"

docker buildx build --platform "${platform}" -t "squirrel:${tag}" --load .

# zstd when both ends have it (multithreaded, far smaller than gzip -1), else gzip.
if command -v zstd >/dev/null && ssh "${host}" 'command -v zstd' >/dev/null; then
	pack=(zstd -T0 -10 -q)
	unpack='zstd -dq'
else
	pack=(gzip -1)
	unpack='gunzip'
fi
# Progress through the image (pv, when installed): a bar on a terminal, a
# percentage every 5 s otherwise (logs).
size="$(docker image inspect --format '{{.Size}}' "squirrel:${tag}")"
progress() {
	if ! command -v pv >/dev/null; then
		cat
	elif [[ -t 2 ]]; then
		pv -s "${size}"
	else
		pv -f -n -i 5 -s "${size}"
	fi
}
echo "ship: copying squirrel:${tag} to ${host} (${pack[0]})"
docker save "squirrel:${tag}" | progress | "${pack[@]}" | ssh "${host}" "${unpack} | docker load"

ssh "${host}" 'mkdir -p ~/squirrel && test -f ~/squirrel/.env' || {
	echo "ship: create ~/squirrel/.env on ${host} first (deploy/env.example)" >&2
	exit 1
}
scp -q deploy/docker-compose.yml "${host}:squirrel/docker-compose.yml"
ssh "${host}" "cd ~/squirrel \
	&& docker tag squirrel:${tag} squirrel:latest \
	&& sed -i 's/^SQUIRREL_TAG=.*/SQUIRREL_TAG=${tag}/' .env \
	&& { grep -q '^SQUIRREL_IMAGE=' .env && sed -i 's/^SQUIRREL_IMAGE=.*/SQUIRREL_IMAGE=squirrel/' .env || echo SQUIRREL_IMAGE=squirrel >> .env; } \
	&& docker compose up -d --remove-orphans \
	&& docker compose ps"
echo "ship: ${host} runs squirrel:${tag}"
