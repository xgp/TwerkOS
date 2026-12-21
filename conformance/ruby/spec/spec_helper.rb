# frozen_string_literal: true

# The unchanged workos gem against this stack's env-d, the environment that answers as
# https://api.workos.com (D-28). See README.md for how the container reaches it.
require "json"
require "base64"
require "net/http"
require "uri"
require "cgi"
require "socket"
require "securerandom"
require "fileutils"
require "workos"

ROOT = File.expand_path("../../..", __dir__)
EVIDENCE = File.join(ROOT, "conformance", "evidence", "ruby")
PASSWORD = "correct horse battery staple"
STACK = JSON.parse(File.read(File.join(ROOT, "local", "stack.json")))
ENV_NAME = ENV.fetch("TWERKOS_ENV", "env-d")
ENVD = STACK.fetch("envs").fetch(ENV_NAME)
KEYCLOAK = ENV.fetch("KEYCLOAK_URL", "http://keycloak:8080")
SUITE = ENV.fetch("RUBY_SUITE", "latest")
SDK_LABEL = "workos (Ruby) #{WorkOS::VERSION}"
CALLBACK = "http://localhost:3999/callback" # registered on every environment's application (stack/setup/setup.mjs)
UNKNOWN_DIR = "directory_01AAAAAAAAAAAAAAAAAAAAAAAA"

abort "env-d must answer as api.workos.com:443 for this gem" unless ENVD["origin"] == "https://api.workos.com"

module Helpers
  def tag
    @tag ||= format("%x%04x", (Time.now.to_f * 1000).to_i, rand(16**4))
  end

  def claims(token)
    JSON.parse(Base64.urlsafe_decode64(token.split(".")[1].then { |p| p + "=" * (-p.length % 4) }))
  end

  def evidence
    @evidence ||= {"sdk" => SDK_LABEL, "suite" => SUITE}
  end

  # A raw request; returns [status, parsed body or text, response].
  def http(method, url, body: nil, form: nil, headers: {})
    uri = URI(url)
    req = Net::HTTP.const_get(method.to_s.capitalize).new(uri)
    headers.each { |k, v| req[k] = v }
    if form
      req.set_form_data(form)
    elsif body
      req["content-type"] ||= "application/json"
      req.body = body.is_a?(String) ? body : JSON.generate(body)
    end
    res = Net::HTTP.start(uri.host, uri.port, use_ssl: uri.scheme == "https") { |h| h.request(req) }
    parsed = begin
      res.body.to_s.empty? ? nil : JSON.parse(res.body)
    rescue JSON::ParserError
      res.body
    end
    [res.code.to_i, parsed, res]
  end

  # The admin UI's API, as the stack's master admin.
  def dashboard(method, path, body = nil)
    token = http(:post, "#{KEYCLOAK}/realms/master/protocol/openid-connect/token",
      form: {grant_type: "password", client_id: "admin-cli", username: "admin", password: "admin"})[1]["access_token"]
    status, out = http(method, "#{KEYCLOAK}/admin/realms/#{ENVD["realm"]}/workos/dashboard#{path}", body: body,
      headers: {"authorization" => "Bearer #{token}"})
    raise "#{method} #{path} -> #{status} #{out}" unless [200, 201].include?(status)
    out
  end

  def kc_admin(method, path, body = nil)
    token = http(:post, "#{KEYCLOAK}/realms/master/protocol/openid-connect/token",
      form: {grant_type: "password", client_id: "admin-cli", username: "admin", password: "admin"})[1]["access_token"]
    http(method, "#{KEYCLOAK}/admin/realms#{path}", body: body, headers: {"authorization" => "Bearer #{token}"})
  end

  # A request to WorkOS's SCIM URL of the directory, as an IdP sends it.
  def scim(d, method, path, body = nil)
    headers = {"authorization" => "Bearer #{d["token"]}", "accept" => "application/scim+json"}
    headers["content-type"] = "application/scim+json" if body
    http(method, "#{ENVD["origin"]}/scim/v2.0/#{d["external_key"]}/#{path}", body: body, headers: headers)
  end

  def wire(method, path)
    http(method, "#{ENVD["origin"]}#{path}", headers: {"authorization" => "Bearer #{ENVD["apiKey"]}"})
  end
end

# A small browser: follows redirects, keeps cookies per host, submits Keycloak's login form and
# auto-posting (SAML) forms, and stops at the application callback without requesting it.
class MiniBrowser
  attr_reader :navigations, :last_html

  def initialize
    @jar = Hash.new { |h, k| h[k] = {} }
    @navigations = []
  end

  # Returns the callback URI (with code and state) or raises with the last page.
  def sign_in(url, email: nil, password: PASSWORD, max_steps: 30)
    method, target, form = :get, URI(url), nil
    max_steps.times do
      return target if target.to_s.start_with?(CALLBACK)
      @navigations << "#{method.upcase} #{target.to_s[0, 160]}"
      res = request(method, target, form)
      if res.is_a?(Net::HTTPRedirection)
        method, target, form = :get, URI.join(target.to_s, res["location"]), nil
        next
      end
      html = @last_html = res.body.to_s
      action, fields = form_of(html)
      unless action
        summary = html[/"message":\s*\{[^}]*?"summary":\s*"([^"]*)"/m, 1] # the login theme's kcContext
        raise "stuck at #{res.code} #{target}: #{summary || html.gsub(/<[^>]+>/, " ").squeeze(" ")[0, 400]}"
      end
      if fields.key?("username") || fields.key?("password")
        raise "a login form but no email to give" unless email
        fields["username"] = email if fields.key?("username")
        fields["password"] = password if html.include?('name="password"')
      end
      method, target, form = :post, URI.join(target.to_s, action), fields
    end
    raise "too many steps: #{@navigations.last(5).join(" | ")}"
  end

  private

  def form_of(html)
    # the stack's login theme renders Keycloak's SAML POST binding page in script, from kcContext.samlPost
    if (post = html[/"samlPost":\s*\{(.*?)\n\s*\}/m, 1])
      get = ->(k) { post[/"#{k}":\s*"([^"]*)"/, 1] }
      fields = {"SAMLRequest" => get["SAMLRequest"], "SAMLResponse" => get["SAMLResponse"], "RelayState" => get["relayState"]}.compact
      return [get["url"], fields] if get["url"]
    end
    f = html[/<form\b[^>]*>.*?<\/form>/m] or return nil
    action = CGI.unescapeHTML(f[/action="([^"]*)"/, 1].to_s)
    fields = {}
    f.scan(/<input\b[^>]*>/).each do |i|
      name = i[/name="([^"]*)"/, 1] or next
      fields[name] = CGI.unescapeHTML(i[/value="([^"]*)"/, 1].to_s)
    end
    [action, fields]
  end

  def request(method, uri, form)
    req = (method == :post) ? Net::HTTP::Post.new(uri) : Net::HTTP::Get.new(uri)
    req.set_form_data(form) if form
    cookies = @jar[uri.host]
    req["cookie"] = cookies.map { |k, v| "#{k}=#{v}" }.join("; ") unless cookies.empty?
    res = Net::HTTP.start(uri.host, uri.port, use_ssl: uri.scheme == "https") { |h| h.request(req) }
    Array(res.get_fields("set-cookie")).each do |c|
      name, value = c.split(";", 2).first.split("=", 2)
      if c =~ /max-age=0|expires=Thu, 01[- ]Jan[- ]1970/i
        @jar[uri.host].delete(name)
      else
        @jar[uri.host][name] = value
      end
    end
    res
  end
end

# A webhook receiver inside this container; Keycloak reaches it by the container's name on the compose network.
class Receiver
  attr_reader :got, :url

  def initialize(port: Integer(ENV.fetch("RECEIVER_PORT", "29100")))
    @got = []
    @server = TCPServer.new("0.0.0.0", port)
    @url = "http://#{ENV.fetch("RUBY_CONTAINER", "twerkos-ruby-sdk")}:#{port}/hook"
    @thread = Thread.new { loop { handle(@server.accept) } }
  end

  def close
    @thread.kill
    @server.close
  end

  private

  def handle(sock)
    line = sock.gets.to_s
    headers = {}
    while (l = sock.gets) && l != "\r\n"
      k, v = l.split(":", 2)
      headers[k.strip.downcase] = v.to_s.strip
    end
    body = sock.read(headers["content-length"].to_i)
    @got << {"headers" => headers, "body" => body} if line.start_with?("POST")
    sock.write("HTTP/1.1 200 OK\r\ncontent-length: 2\r\nconnection: close\r\n\r\nok")
  rescue StandardError
    nil
  ensure
    sock.close rescue nil
  end
end

RSpec.configure do |config|
  config.include Helpers
  config.expect_with(:rspec) { |c| c.max_formatted_output_length = 2000 }
  config.after do |example|
    FileUtils.mkdir_p(EVIDENCE)
    name = "#{SUITE}_#{example.metadata[:id_name] || example.description.downcase.gsub(/[^a-z0-9]+/, "_")}"
    data = evidence.merge("test" => example.full_description,
      "result" => example.exception ? "failed" : "passed",
      "error" => example.exception&.then { |e| "#{e.class}: #{e.message[0, 600]}" })
    File.write(File.join(EVIDENCE, "#{name}.json"), JSON.pretty_generate(data))
  end
end
