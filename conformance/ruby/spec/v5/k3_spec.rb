# frozen_string_literal: true

# K3 (conformance/python/test_python_sdk.py) through workos 5.26.0, as far as that version has the methods.
# What 5.26.0 lacks is listed in README.md; nothing here goes around the gem except creating a webhook
# endpoint and the Directory Sync seeding, as the Python suite does.
RSpec.describe "K3 through workos 5.26.0" do
  before(:context) { WorkOS.configure { |c| c.key = ENVD["apiKey"] } }

  let(:um) { WorkOS::UserManagement }
  let(:orgs) { WorkOS::Organizations }
  let(:cid) { ENVD["clientId"] }

  def new_user(prefix = "rb5", **kw)
    um.create_user(email: "#{prefix}-#{tag}@example.test", password: PASSWORD, email_verified: true, **kw)
  end

  def fails(klass = WorkOS::WorkOSError)
    yield
    raise RSpec::Expectations::ExpectationNotMetError, "expected #{klass}, nothing was raised"
  rescue klass => e
    (evidence["errors"] ||= []) << [e.class.name, e.http_status, e.code, e.error].compact
    e
  end

  it "headless sign-in: password, refresh with rotation, organization selection and switch, revoke", id_name: "k3_headless_sign_in" do
    a = orgs.create_organization(name: "Rb5 a #{tag}")
    b = orgs.create_organization(name: "Rb5 b #{tag}")
    u = new_user
    um.create_organization_membership(user_id: u.id, organization_id: a.id, role_slug: "admin")
    wrong = fails(WorkOS::InvalidRequestError) { um.authenticate_with_password(email: u.email, password: "wrong password 1", client_id: cid) }
    expect(wrong.code).to eq("invalid_credentials")
    s = um.authenticate_with_password(email: u.email, password: PASSWORD, client_id: cid)
    c = claims(s.access_token)
    expect([s.user.id, s.organization_id]).to eq([u.id, a.id])
    expect([c["org_id"], c["role"], c["roles"]]).to eq([a.id, "admin", ["admin"]])
    r = um.authenticate_with_refresh_token(refresh_token: s.refresh_token, client_id: cid)
    expect(r.refresh_token).not_to eq(s.refresh_token)
    expect(claims(r.access_token)["sid"]).to eq(c["sid"])
    um.create_organization_membership(user_id: u.id, organization_id: b.id)
    sel = fails(WorkOS::ForbiddenRequestError) { um.authenticate_with_password(email: u.email, password: PASSWORD, client_id: cid) }
    expect(sel.code).to eq("organization_selection_required")
    pending = sel.data["pending_authentication_token"]
    chosen = um.authenticate_with_organization_selection(client_id: cid, pending_authentication_token: pending, organization_id: b.id)
    expect(chosen.organization_id).to eq(b.id)
    expect(claims(chosen.access_token)["role"]).to eq("member")
    switched = um.authenticate_with_refresh_token(refresh_token: chosen.refresh_token, client_id: cid, organization_id: a.id)
    expect(switched.organization_id).to eq(a.id)
    expect(claims(switched.access_token)["role"]).to eq("admin")
    um.revoke_session(session_id: claims(switched.access_token)["sid"])
    fails(WorkOS::InvalidRequestError) { um.authenticate_with_refresh_token(refresh_token: switched.refresh_token, client_id: cid) }
    evidence.update("claims" => c)
  end

  it "management writes: organizations, users, memberships, lists, deletes", id_name: "k3_management_writes" do
    o = orgs.create_organization(name: "Rb5 #{tag}", external_id: "rb5-#{tag}", domain_data: [{domain: "rb5-#{tag}.example.test", state: "pending"}])
    expect(o.id).to start_with("org_")
    expect(o.external_id).to eq("rb5-#{tag}")
    up = orgs.update_organization(organization: o.id, name: "Rb5 renamed #{tag}")
    expect(up.name).to eq("Rb5 renamed #{tag}")
    dup = fails(WorkOS::InvalidRequestError) { orgs.create_organization(name: "x", external_id: "rb5-#{tag}") }
    expect(dup.code).to eq("external_id_already_used")
    u = new_user(first_name: "Ru", last_name: "By")
    u2 = um.update_user(id: u.id, first_name: "Changed", external_id: "rb5u-#{tag}")
    expect([u2.first_name, u2.external_id]).to eq(["Changed", "rb5u-#{tag}"])
    m = um.create_organization_membership(user_id: u.id, organization_id: o.id)
    expect(m.status).to eq("active")
    expect(m.role[:slug]).to eq("member")
    m2 = um.update_organization_membership(id: m.id, role_slugs: %w[member admin])
    expect(m2.roles.map { |x| x[:slug] }).to eq(%w[admin member])
    expect(um.deactivate_organization_membership(id: m.id).status).to eq("inactive")
    expect(um.list_organization_memberships(user_id: u.id).data.map(&:id)).to eq([])
    expect(um.list_organization_memberships(user_id: u.id, statuses: ["inactive"]).data.map(&:id)).to eq([m.id])
    expect(um.reactivate_organization_membership(id: m.id).status).to eq("active")
    expect(um.list_users(organization_id: o.id).data.map(&:id)).to eq([u.id])
    expect(orgs.list_organizations(limit: 100).data.map(&:id)).to include(o.id)
    um.delete_organization_membership(id: m.id)
    fails(WorkOS::NotFoundError) { um.get_organization_membership(id: m.id) }
    um.delete_user(id: u.id)
    fails(WorkOS::NotFoundError) { um.get_user(id: u.id) }
    orgs.delete_organization(id: o.id)
    fails(WorkOS::NotFoundError) { orgs.get_organization(id: o.id) }
    evidence.update("organization" => o.id, "membership" => m.id)
  end

  it "organization roles list", id_name: "k3_roles" do
    o = orgs.create_organization(name: "Rb5 roles #{tag}")
    roles = orgs.list_organization_roles(organization_id: o.id).data
    expect(roles.map(&:slug)).to include("admin", "member")
    expect(roles.first.type).to eq("EnvironmentRole")
    evidence["roles"] = roles.map(&:slug)
  end

  it "invitations: send, find, list, get, revoke", id_name: "k3_invitations" do
    o = orgs.create_organization(name: "Rb5 inv #{tag}")
    u = new_user
    inv = um.send_invitation(email: u.email, organization_id: o.id, role_slug: "admin", expires_in_days: 3)
    expect(inv.state).to eq("pending")
    expect(inv.token).to be_a(String)
    expect(um.find_invitation_by_token(token: inv.token).id).to eq(inv.id)
    expect(um.list_invitations(organization_id: o.id).data.map(&:id)).to eq([inv.id])
    expect(um.get_invitation(id: inv.id).state).to eq("pending")
    expect(um.revoke_invitation(id: inv.id).state).to eq("revoked")
    again = fails(WorkOS::InvalidRequestError) { um.revoke_invitation(id: inv.id) }
    expect(again.code).to eq("invite_not_pending")
    evidence["invitation"] = inv.id
  end

  it "events and webhook verification (the endpoint is made through the API directly: 5.26.0 has no method)", id_name: "k3_events_and_webhook_verification" do
    receiver = Receiver.new
    start = (Time.now.utc - 2).strftime("%Y-%m-%dT%H:%M:%S.000Z")
    status, ep = http(:post, "#{ENVD["origin"]}/webhook_endpoints", body: {endpoint_url: receiver.url, events: %w[user.created organization.created]},
      headers: {"authorization" => "Bearer #{ENVD["apiKey"]}"})
    expect(status).to eq(201).or eq(200)
    begin
      u = um.create_user(email: "rb5-hook-#{tag}@example.test", first_name: "Zoë")
      o = orgs.create_organization(name: "Rb5 hook #{tag}")
      events = WorkOS::Events.list_events(events: %w[user.created organization.created], range_start: start, limit: 100).data
      mine = events.select { |e| [u.id, o.id].include?(e.data[:id]) }
      expect(mine.map(&:event)).to eq(%w[user.created organization.created])
      100.times { break if receiver.got.length >= 2; sleep 0.2 }
      expect(receiver.got.length).to eq(2)
      verified = receiver.got.map do |d|
        sig = d["headers"]["workos-signature"]
        event = WorkOS::Webhooks.construct_event(payload: d["body"], sig_header: sig, secret: ep["secret"])
        expect { WorkOS::Webhooks.construct_event(payload: d["body"], sig_header: sig, secret: "wrong-secret") }.to raise_error(WorkOS::SignatureVerificationError)
        event.event
      end
      expect(verified).to eq(%w[user.created organization.created])
      evidence.update("events" => mine.map(&:id), "verified" => verified)
    ensure
      http(:delete, "#{ENVD["origin"]}/webhook_endpoints/#{ep["id"]}", headers: {"authorization" => "Bearer #{ENVD["apiKey"]}"})
      receiver.close
    end
  end

  it "portal link and unsupported intents", id_name: "k3_portal_link_and_unsupported" do
    o = orgs.create_organization(name: "Rb5 portal #{tag}")
    expect(WorkOS::Portal.generate_link(organization: o.id, intent: "sso")).to start_with("#{ENVD["origin"]}/portal/launch/")
    expect(WorkOS::Portal.generate_link(organization: o.id, intent: "dsync")).to start_with("#{ENVD["origin"]}/portal/launch/")
    unsupported = fails(WorkOS::APIError) { WorkOS::Portal.generate_link(organization: o.id, intent: "audit_logs") }
    expect(unsupported.http_status).to eq(501)
    nf = fails(WorkOS::NotFoundError) { WorkOS::DirectorySync.list_users(directory: "directory_x") }
    expect(nf.http_status).to eq(404)
    evidence["unsupported"] = [unsupported.http_status, nf.http_status]
  end

  it "Directory Sync: directories, users, groups, delete", id_name: "k3_directory_sync" do
    ds = WorkOS::DirectorySync
    t = tag
    domain = "rb5ds-#{t}.example.test"
    org = orgs.create_organization(name: "Rb5 dsync #{t}", domain_data: [{domain: domain, state: "pending"}])
    d = dashboard(:post, "/organizations/#{org.id}/directory", {name: "Rb5 dsync #{t}", type: "azure scim v2.0"})
    d["token"] = dashboard(:post, "/directories/#{d["id"]}/tokens")["value"]
    emails = %w[a b].map { |x| "rb5ds-#{x}-#{t}@example.test" }
    scim_ids = emails.to_h do |e|
      status, body = scim(d, :post, "Users", {"schemas" => ["urn:ietf:params:scim:schemas:core:2.0:User"], "userName" => e, "externalId" => SecureRandom.uuid,
        "name" => {"givenName" => "Pia", "familyName" => "Sync"}, "emails" => [{"value" => e, "primary" => true}], "active" => true})
      raise "SCIM #{status} #{body}" unless status == 201
      sleep 0.005
      [e, body["id"]]
    end
    status, g = scim(d, :post, "Groups", {"schemas" => ["urn:ietf:params:scim:schemas:core:2.0:Group"], "displayName" => "Rb5 eng #{t}", "externalId" => "rb5eng-#{t}",
      "members" => [{"value" => scim_ids[emails[0]]}]})
    raise "SCIM group #{status}" unless status == 201
    one = ds.get_directory(id: d["id"])
    expect([one.state, one.organization_id, one.type]).to eq(["linked", org.id, "azure scim v2.0"])
    expect(ds.list_directories(organization_id: org.id).data.map(&:id)).to eq([d["id"]])
    expect(ds.list_directories(domain: domain).data.map(&:id)).to eq([d["id"]])
    users = ds.list_users(directory: d["id"]).data
    expect(users.map(&:email)).to eq(emails.reverse)
    groups = ds.list_groups(directory: d["id"]).data
    expect(groups.map(&:name)).to eq(["Rb5 eng #{t}"])
    expect(ds.list_users(group: groups[0].id).data.map(&:email)).to eq([emails[0]])
    expect(ds.list_groups(user: users.last.id).data.map(&:id)).to eq([groups[0].id])
    ua = ds.get_user(users.last.id)
    expect(ua.email).to eq(emails[0])
    expect(ua.groups.map { |x| x[:id] }).to eq([groups[0].id])
    expect(ds.get_group(groups[0].id).name).to eq("Rb5 eng #{t}")
    fails(WorkOS::NotFoundError) { ds.get_directory(id: UNKNOWN_DIR) }
    ds.delete_directory(d["id"])
    fails(WorkOS::NotFoundError) { ds.get_directory(id: d["id"]) }
    evidence.update("directory" => d["id"], "users" => users.map(&:id), "groups" => groups.map(&:id))
  end
end
