#!/bin/bash
# NOT YET RUN: the first attempt was refused by the agent session's permission system
# (runs a downloaded browser as root with --no-sandbox). Untested code; written for Zoot
# Suit Riot (its docs/plan.md), when the reader was a separate app.
# Checks the built reader assets in Chrome for Testing 119 (the Tab S2's last WebView).
# From the parent directory of the repo:
#   docker compose run --rm --user 0 -v <chrome-linux64 dir>:/chrome:ro -v <docs dir>:/docs:ro \
#     reader-build riot/tools/chrome119/run.sh /docs/demo.pdf pdf /docs/out.png [/docs/annotations.json]
# Chrome for Testing 119: https://storage.googleapis.com/chrome-for-testing-public/119.0.6045.105/linux64/chrome-linux64.zip
set -euo pipefail
cd "$(dirname "$0")"
if ! ldconfig -p | grep -q libnss3; then
	apt-get update -qq >/dev/null
	apt-get install -y -qq libnss3 libatk-bridge2.0-0 libatk1.0-0 libgbm1 libxkbcommon0 libgtk-3-0 \
		libasound2 libxcomposite1 libxdamage1 libxrandr2 libpango-1.0-0 libcairo2 libcups2 fonts-dejavu-core >/dev/null
fi
[ -d node_modules ] || npm install --no-audit --no-fund --silent
node check.mjs /chrome/chrome "$(cd ../../src/main/assets/reader && pwd)" "$@"
