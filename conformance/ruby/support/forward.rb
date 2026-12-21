# frozen_string_literal: true

# A plain TCP forwarder: 127.0.0.1:443 and 127.0.0.1:8443 to Caddy's 8443 on the compose network.
# The container maps api.workos.com and idp.localhost to 127.0.0.1, so the gem's fixed
# https://api.workos.com:443 reaches env-d (Caddy's `https://api.workos.com:8443` site) and the
# stand-in IdP's https://idp.localhost:8443 reaches Caddy too. TLS is end to end between Ruby and
# Caddy (SNI and certificate unchanged); this only moves bytes.
require "socket"

UPSTREAM = [ENV.fetch("FORWARD_HOST", "caddy"), Integer(ENV.fetch("FORWARD_PORT", "8443"))].freeze

def pipe(a, b)
  Thread.new do
    IO.copy_stream(a, b)
  rescue StandardError
    nil
  ensure
    b.close_write rescue nil
  end
end

[443, 8443].map do |port|
  server = TCPServer.new("127.0.0.1", port)
  Thread.new do
    loop do
      client = server.accept
      Thread.new(client) do |c|
        up = TCPSocket.new(*UPSTREAM)
        [pipe(c, up), pipe(up, c)].each(&:join)
      rescue StandardError
        nil
      ensure
        c.close rescue nil
        up&.close rescue nil
      end
    end
  end
end.each(&:join)
