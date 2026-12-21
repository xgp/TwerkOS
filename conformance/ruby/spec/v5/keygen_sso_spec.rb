# frozen_string_literal: true

# Keygen's SSO flow through workos 5.26.0, the version Keygen pins, with Keygen's own calls:
#   WorkOS::SSO.authorization_url(client_id:, organization:, redirect_uri:, login_hint:, state:, domain_hint:)
#   WorkOS::SSO.profile_and_token(client_id:, code:)  -> profile id, email, organization_id, connection_id, idp_id
# The gem reads WORKOS_API_HOSTNAME (unset here: api.workos.com) and always uses HTTPS on 443.
RSpec.describe "Keygen's SSO flow (workos 5.26.0)" do
  before(:context) { WorkOS.configure { |c| c.key = ENVD["apiKey"] } }

  def connections
    status, body = wire(:get, "/connections?limit=100")
    raise "connections #{status}" unless status == 200
    body["data"]
  end

  def fails(klass = WorkOS::WorkOSError)
    yield
    raise RSpec::Expectations::ExpectationNotMetError, "expected #{klass}, nothing was raised"
  rescue klass => e
    (evidence["errors"] ||= []) << [e.class.name, e.http_status, e.code, e.error].compact
    e
  end

  [["Globex SSO", "sam@globex.test"], ["Initech SSO", "ian@initech.test"]].each do |name, email|
    it "SP-initiated through #{name} by organization, as Keygen calls it (#{email})", id_name: "keygen_sso_#{name.split.first.downcase}" do
      conn = connections.find { |c| c["name"] == name }
      state = "keygen-#{tag}"
      url = WorkOS::SSO.authorization_url(client_id: ENVD["clientId"], organization: conn["organization_id"], redirect_uri: CALLBACK,
        login_hint: email, state: state, domain_hint: email.split("@").last)
      expect(url).to start_with("https://api.workos.com/sso/authorize?")
      b = MiniBrowser.new
      landed = b.sign_in(url, email: email)
      q = URI.decode_www_form(landed.query).to_h
      expect(q["state"]).to eq(state)
      res = WorkOS::SSO.profile_and_token(client_id: ENVD["clientId"], code: q["code"])
      p = res.profile
      expect(p.id).to match(/\Aprof_[0-9A-Z]{26}\z/)
      expect(p.email).to eq(email)
      expect(p.organization_id).to eq(conn["organization_id"])
      expect(p.connection_id).to eq(conn["id"])
      expect(p.idp_id).to be_a(String)
      expect(p.idp_id).not_to be_empty
      expect(res.access_token).to be_a(String)
      expect(WorkOS::SSO.get_profile(access_token: res.access_token).id).to eq(p.id)
      replay = fails(WorkOS::InvalidRequestError) { WorkOS::SSO.profile_and_token(client_id: ENVD["clientId"], code: q["code"]) }
      expect([replay.http_status, replay.error]).to eq([400, "invalid_grant"])
      evidence.update("authorization_url_params" => URI.decode_www_form(URI(url).query).to_h.keys,
        "navigations" => b.navigations, "profile" => {"id" => p.id, "email" => p.email, "organization_id" => p.organization_id,
          "connection_id" => p.connection_id, "connection_type" => p.connection_type, "idp_id" => p.idp_id})
    end
  end

  it "a bad code is 400 invalid_grant through profile_and_token", id_name: "keygen_sso_bad_code" do
    e = fails(WorkOS::InvalidRequestError) { WorkOS::SSO.profile_and_token(client_id: ENVD["clientId"], code: "nope") }
    expect([e.http_status, e.error]).to eq([400, "invalid_grant"])
    evidence["error_description"] = e.error_description
  end

  # IdP-initiated: the stand-in IdP (realm corp) has no IdP-initiated URL for env-d's SAML client. To try one, this
  # sets it on that client for the duration of the test (and removes it after), starts the sign-in at the IdP,
  # and records where the browser ends up. No `state` exists in this flow. The IdP's default RelayState names the
  # application and redirect URI (`client_id=…&redirect_uri=…`, as WorkOS reads it, D-135): env-d's default
  # application is the custom-UI example, so without it the sign-in would go there.
  it "IdP-initiated SAML sign-in (no state) reaches the application with a code", id_name: "keygen_sso_idp_initiated" do
    status, clients = kc_admin(:get, "/corp/clients?clientId=#{URI.encode_www_form_component("#{ENVD["origin"]}/realms/#{ENVD["realm"]}")}")
    raise "corp client #{status}" unless status == 200 && clients.length == 1
    client = clients[0]
    name = "rb-eval-#{tag}"
    original = client["attributes"].dup
    relay = URI.encode_www_form(client_id: ENVD["clientId"], redirect_uri: CALLBACK)
    begin
      kc_admin(:put, "/corp/clients/#{client["id"]}", client.merge("attributes" => original.merge("saml_idp_initiated_sso_url_name" => name, "saml_idp_initiated_sso_relay_state" => relay)))
      b = MiniBrowser.new
      landed = nil
      outcome = begin
        landed = b.sign_in("https://idp.localhost:8443/realms/corp/protocol/saml/clients/#{name}", email: "ian@initech.test")
        {"landed" => landed.to_s.sub(/code=[^&]+/, "code=<code>")}
      rescue StandardError => e
        {"stopped" => e.message[0, 300]}
      end
      evidence.update("navigations" => b.navigations, "outcome" => outcome)
      expect(outcome).to have_key("landed")
      q = URI.decode_www_form(landed.query).to_h
      expect(q).not_to have_key("state")
      p = WorkOS::SSO.profile_and_token(client_id: ENVD["clientId"], code: q["code"]).profile
      expect(p.email).to eq("ian@initech.test")
    ensure
      # Keycloak keeps attributes left out of an update; an empty value is its "none"
      kc_admin(:put, "/corp/clients/#{client["id"]}", client.merge("attributes" => original.merge("saml_idp_initiated_sso_url_name" => original["saml_idp_initiated_sso_url_name"].to_s, "saml_idp_initiated_sso_relay_state" => original["saml_idp_initiated_sso_relay_state"].to_s)))
    end
  end
end
