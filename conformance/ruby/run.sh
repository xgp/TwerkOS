#!/usr/bin/env bash
# Runs the RSpec suite in a ruby:3.4 container on the stack's compose network (see README.md).
#   conformance/ruby/run.sh            # workos 11.1.0, spec/latest
#   conformance/ruby/run.sh v5         # workos 5.26.0, spec/v5 (Keygen's pin)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
which="${1:-latest}"
gemfile=Gemfile; [ "$which" = v5 ] && gemfile=Gemfile.v5
# gems go outside the repo (default: a scratch directory); override with RUBY_BUNDLE_DIR
bundle_dir="${RUBY_BUNDLE_DIR:-${TMPDIR:-/tmp}/twerkos-ruby-bundle}"
mkdir -p "$bundle_dir"
network="${TWERKOS_NETWORK:-twerkos_default}"
name="${RUBY_CONTAINER:-twerkos-ruby-sdk}"
shift || true
exec docker run --rm --name "$name" --network "$network" \
  --add-host api.workos.com:127.0.0.1 --add-host idp.localhost:127.0.0.1 \
  -v "$root:/repo" -v "$bundle_dir:/bundle" -w /repo/conformance/ruby \
  -e BUNDLE_PATH=/bundle -e BUNDLE_GEMFILE="/repo/conformance/ruby/$gemfile" \
  -e RUBY_SUITE="$which" -e RUBY_CONTAINER="$name" \
  -e KEYCLOAK_URL="${KEYCLOAK_URL:-http://keycloak:8080}" \
  ruby:3.4-slim sh -c '
    cat /etc/ssl/certs/ca-certificates.crt /repo/local/caddy-root.crt > /tmp/ca-bundle.crt
    export SSL_CERT_FILE=/tmp/ca-bundle.crt
    mkdir -p /repo/conformance/evidence/ruby
    bundle install --quiet >/dev/null
    ruby support/forward.rb & sleep 0.3
    [ $# -gt 0 ] || set -- spec/$RUBY_SUITE
    bundle exec rspec "$@" --format documentation --format RspecJunitFormatter --out /repo/conformance/evidence/ruby/ruby-sdk-$RUBY_SUITE.junit.xml
  ' sh "$@"
