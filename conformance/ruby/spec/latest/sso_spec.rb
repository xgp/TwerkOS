# frozen_string_literal: true

# Standalone SSO through workos 11.x: the authorization URL, a real sign-in at the stand-in corporate IdP
# (Keycloak realm `corp`, OIDC for Globex and SAML for Initech), the code exchange and the profile.
RSpec.describe "SSO (workos 11.x)" do
  let(:w) { WorkOS::Client.new(api_key: ENVD["apiKey"], client_id: ENVD["clientId"]) }
  let(:conns) { w.sso.list_connections(limit: 100).data }

  [["Globex SSO", "sam@globex.test", :connection], ["Globex SSO", "gina@globex.test", :organization], ["Initech SSO", "ian@initech.test", :connection]].each do |name, email, by|
    it "signs in through #{name} by #{by} and exchanges the code (#{email})", id_name: "sso_#{name.split.first.downcase}_by_#{by}" do
      conn = conns.find { |c| c.name == name }
      sel = (by == :connection) ? {connection: conn.id} : {organization: conn.organization_id}
      state = "state-#{tag}"
      url = w.sso.get_authorization_url(redirect_uri: CALLBACK, state: state, login_hint: email, domain_hint: email.split("@").last, **sel)
      expect(URI(url).host).to eq("api.workos.com")
      expect(URI(url).path).to eq("/sso/authorize")
      b = MiniBrowser.new
      landed = b.sign_in(url, email: email)
      q = URI.decode_www_form(landed.query).to_h
      expect(q["state"]).to eq(state)
      res = w.sso.get_profile_and_token(code: q["code"])
      p = res.profile
      expect(p.id).to match(/\Aprof_[0-9A-Z]{26}\z/)
      expect(p.email).to eq(email)
      expect(p.connection_id).to eq(conn.id)
      expect(p.organization_id).to eq(conn.organization_id)
      expect(p.idp_id).not_to be_nil
      expect(p.connection_type.to_s).to eq(conn.connection_type.to_s)
      again = w.sso.get_profile(request_options: {api_key: res.access_token})
      expect(again.id).to eq(p.id)
      expect { w.sso.get_profile_and_token(code: q["code"]) }.to raise_error(WorkOS::InvalidRequestError) { |e| evidence["replay"] = [e.http_status, e.code, e.body["error"]] }
      evidence.update("navigations" => b.navigations, "profile" => p.to_h.reject { |k, _| k.to_s == "raw_attributes" }, "status" => res.last_response&.http_status)
    end
  end
end
