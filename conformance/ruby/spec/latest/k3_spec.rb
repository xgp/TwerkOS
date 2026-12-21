# frozen_string_literal: true

# K3 (conformance/python/test_python_sdk.py) through the unchanged workos gem 11.x, against env-d.
OMS = WorkOS::OrganizationMembershipService

RSpec.describe "K3 through workos 11.x" do
  let(:workos) { WorkOS::Client.new(api_key: ENVD["apiKey"], client_id: ENVD["clientId"]) }
  let(:um) { workos.user_management }
  let(:ms) { workos.organization_membership }

  def new_user(prefix = "rb", **kw)
    um.create_user(email: "#{prefix}-#{tag}@example.test", password: WorkOS::UserManagement::PasswordPlaintext.new(password: PASSWORD), email_verified: true, **kw)
  end

  # Runs the block, expects a WorkOS error and returns it; records class, status and code.
  def fails(klass = WorkOS::Error)
    yield
    raise RSpec::Expectations::ExpectationNotMetError, "expected #{klass}, nothing was raised"
  rescue klass => e
    (evidence["errors"] ||= []) << [e.class.name, e.http_status, e.code].compact
    e
  end

  it "headless sign-in: password, refresh with rotation, organization selection and switch, revoke", id_name: "k3_headless_sign_in" do
    a = workos.organizations.create_organization(name: "Rb a #{tag}")
    b = workos.organizations.create_organization(name: "Rb b #{tag}")
    u = new_user
    ms.create_organization_membership(user_id: u.id, organization_id: a.id, role: OMS::RoleSingle.new(role_slug: "admin"))
    wrong = fails(WorkOS::InvalidRequestError) { um.authenticate_with_password(email: u.email, password: "wrong password 1") }
    expect(wrong.code).to eq("invalid_credentials")
    s = um.authenticate_with_password(email: u.email, password: PASSWORD)
    c = claims(s.access_token)
    expect(s.user.id).to eq(u.id)
    expect(s.organization_id).to eq(a.id)
    expect([c["org_id"], c["role"], c["roles"]]).to eq([a.id, "admin", ["admin"]])
    expect(c["permissions"]).to include("organization:manage")
    r = um.authenticate_with_refresh_token(refresh_token: s.refresh_token)
    expect(r.refresh_token).not_to eq(s.refresh_token)
    expect(claims(r.access_token)["sid"]).to eq(c["sid"])
    # a second membership: selection is required, then a switch through refresh
    ms.create_organization_membership(user_id: u.id, organization_id: b.id)
    sel = fails { um.authenticate_with_password(email: u.email, password: PASSWORD) }
    expect(sel.code).to eq("organization_selection_required")
    pending = sel.body["pending_authentication_token"]
    expect(pending).to be_a(String)
    chosen = um.authenticate_with_organization_selection(pending_authentication_token: pending, organization_id: b.id)
    expect(chosen.organization_id).to eq(b.id)
    expect(claims(chosen.access_token)["role"]).to eq("member")
    switched = um.authenticate_with_refresh_token(refresh_token: chosen.refresh_token, organization_id: a.id)
    expect(switched.organization_id).to eq(a.id)
    expect(claims(switched.access_token)["role"]).to eq("admin")
    um.revoke_session(session_id: claims(switched.access_token)["sid"])
    fails(WorkOS::InvalidRequestError) { um.authenticate_with_refresh_token(refresh_token: switched.refresh_token) }
    evidence.update("claims" => c, "selection_error" => [sel.class.name, sel.http_status, sel.code], "wrong_password_error" => [wrong.class.name, wrong.http_status, wrong.code])
  end

  it "management writes: organizations, domains, users, memberships, lists, deletes", id_name: "k3_management_writes" do
    orgs = workos.organizations
    o = orgs.create_organization(name: "Rb #{tag}", external_id: "rb-#{tag}", metadata: {"tier" => "gold"},
      domain_data: [{domain: "rb-#{tag}.example.test", state: "pending"}])
    expect(o.id).to start_with("org_")
    expect(o.external_id).to eq("rb-#{tag}")
    expect(o.metadata.transform_keys(&:to_s)).to eq({"tier" => "gold"})
    expect(orgs.get_organization_by_external_id(external_id: "rb-#{tag}").id).to eq(o.id)
    up = orgs.update_organization(id: o.id, name: "Rb renamed #{tag}", metadata: {"tier" => nil, "plan" => "x"})
    expect(up.name).to eq("Rb renamed #{tag}")
    expect(up.metadata.transform_keys(&:to_s)).to eq({"plan" => "x"})
    dup = fails(WorkOS::InvalidRequestError) { orgs.create_organization(name: "x", external_id: "rb-#{tag}") }
    expect(dup.code).to eq("external_id_already_used")
    d = workos.organization_domains.create_organization_domain(domain: "rb2-#{tag}.example.test", organization_id: o.id)
    expect([d.state.to_s, d.verification_strategy.to_s]).to eq(%w[pending dns])
    expect(d.verification_token).to be_a(String)
    u = new_user(first_name: "Ru", last_name: "By")
    u2 = um.update_user(id: u.id, first_name: "Changed", metadata: {"k" => "v"}, external_id: "rbu-#{tag}")
    expect(u2.first_name).to eq("Changed")
    expect(u2.metadata.transform_keys(&:to_s)).to eq({"k" => "v"})
    expect(um.get_user_by_external_id(external_id: "rbu-#{tag}").id).to eq(u.id)
    m = ms.create_organization_membership(user_id: u.id, organization_id: o.id)
    expect(m.status.to_s).to eq("active")
    expect(m.role.slug).to eq("member")
    m2 = ms.update_organization_membership(id: m.id, role: OMS::RoleMultiple.new(role_slugs: %w[member admin]))
    expect(m2.roles.map(&:slug)).to eq(%w[admin member])
    expect(ms.deactivate_organization_membership(id: m.id).status.to_s).to eq("inactive")
    expect(ms.list_organization_memberships(user_id: u.id).data.map(&:id)).to eq([])
    expect(ms.list_organization_memberships(user_id: u.id, statuses: ["inactive"]).data.map(&:id)).to eq([m.id])
    expect(ms.reactivate_organization_membership(id: m.id).status.to_s).to eq("active")
    # lists through the SDK's own paging
    expect(um.list_users(organization_id: o.id).auto_paging_each.map(&:id)).to eq([u.id])
    ms.delete_organization_membership(id: m.id)
    fails(WorkOS::NotFoundError) { ms.get_organization_membership(id: m.id) }
    um.delete_user(id: u.id)
    fails(WorkOS::NotFoundError) { um.get_user(id: u.id) }
    orgs.delete_organization(id: o.id)
    fails(WorkOS::NotFoundError) { orgs.get_organization(id: o.id) }
    evidence.update("organization" => o.id, "membership" => m.id, "duplicate_external_id" => dup.code)
  end

  it "roles and permissions: environment and organization roles in the token", id_name: "k3_roles_and_permissions" do
    az = workos.authorization
    az.create_permission(slug: "rb:read-#{tag}", name: "Read")
    az.create_permission(slug: "rb:write-#{tag}", name: "Write")
    role = az.create_environment_role(slug: "rb-role-#{tag}", name: "Rb role")
    expect(role.type.to_s).to eq("EnvironmentRole")
    expect(role.permissions).to eq([])
    expect(az.set_environment_role_permissions(slug: "rb-role-#{tag}", permissions: ["rb:read-#{tag}"]).permissions).to eq(["rb:read-#{tag}"])
    o = workos.organizations.create_organization(name: "Rb roles #{tag}")
    orole = az.create_organization_role(organization_id: o.id, slug: "org-rb-#{tag}", name: "Org rb")
    expect(orole.type.to_s).to eq("OrganizationRole")
    az.set_organization_role_permissions(organization_id: o.id, slug: "org-rb-#{tag}", permissions: ["rb:write-#{tag}"])
    slugs = az.list_organization_roles(organization_id: o.id).data.map(&:slug)
    expect(slugs).to include("rb-role-#{tag}")
    expect(slugs.last).to eq("org-rb-#{tag}")
    # WorkOS answers 409 role_slug_conflict; the gem treats 409 as retryable and raises APIError after its retries
    conflict = fails { az.create_environment_role(slug: "rb-role-#{tag}", name: "again") }
    expect(conflict.http_status).to eq(409)
    expect(conflict.code).to eq("role_slug_conflict")
    u = new_user
    ms.create_organization_membership(user_id: u.id, organization_id: o.id, role: OMS::RoleMultiple.new(role_slugs: ["org-rb-#{tag}", "rb-role-#{tag}"]))
    c = claims(um.authenticate_with_password(email: u.email, password: PASSWORD).access_token)
    expect(c["roles"]).to eq(["rb-role-#{tag}", "org-rb-#{tag}"])
    expect(c["permissions"]).to eq(["rb:read-#{tag}", "rb:write-#{tag}"])
    bad = fails(WorkOS::UnprocessableEntityError) { ms.create_organization_membership(user_id: u.id, organization_id: o.id, role: OMS::RoleSingle.new(role_slug: "no-such-role")) }
    expect(bad.code).to eq("invalid_role")
    evidence.update("claims" => c, "roles" => slugs, "conflict" => [conflict.class.name, conflict.http_status, conflict.code])
  end

  it "invitations: send, find, list, accept through sign-in, revoke", id_name: "k3_invitations" do
    o = workos.organizations.create_organization(name: "Rb inv #{tag}")
    u = new_user
    inv = um.send_invitation(email: u.email, organization_id: o.id, role_slug: "admin", expires_in_days: 3)
    expect(inv.state.to_s).to eq("pending")
    expect(inv.role_slug).to eq("admin")
    expect(inv.token).to be_a(String)
    expect(inv.accept_invitation_url).to be_a(String)
    expect(um.find_invitation_by_token(token: inv.token).id).to eq(inv.id)
    expect(um.list_invitations(organization_id: o.id).data.map(&:id)).to eq([inv.id])
    pending = ms.list_organization_memberships(user_id: u.id, statuses: ["pending"]).data
    expect(pending.map { |m| m.status.to_s }).to eq(["pending"])
    s = um.authenticate_with_password(email: u.email, password: PASSWORD, invitation_token: inv.token)
    expect(s.organization_id).to eq(o.id)
    expect(claims(s.access_token)["role"]).to eq("admin")
    expect(um.get_invitation(id: inv.id).state.to_s).to eq("accepted")
    fails(WorkOS::InvalidRequestError) { um.authenticate_with_password(email: u.email, password: PASSWORD, invitation_token: inv.token) }
    other = um.send_invitation(email: "rb-other-#{tag}@example.test", organization_id: o.id)
    expect(um.revoke_invitation(id: other.id).state.to_s).to eq("revoked")
    again = fails(WorkOS::InvalidRequestError) { um.revoke_invitation(id: other.id) }
    expect(again.code).to eq("invite_not_pending")
    evidence.update("invitation" => inv.id, "accepted_into" => s.organization_id, "pending_membership" => pending[0].id)
  end

  it "events and webhook verification", id_name: "k3_events_and_webhook_verification" do
    receiver = Receiver.new
    start = (Time.now.utc - 2).strftime("%Y-%m-%dT%H:%M:%S.000Z")
    ep = workos.webhooks.create_webhook_endpoint(endpoint_url: receiver.url, events: %w[user.created organization.created])
    begin
      expect(ep.id).to start_with("we_")
      expect(ep.secret).to be_a(String)
      u = um.create_user(email: "rb-hook-#{tag}@example.test", first_name: "Zoë")
      o = workos.organizations.create_organization(name: "Rb hook #{tag}")
      first = workos.events.list_events(events: %w[user.created organization.created], range_start: start, limit: 100)
      # The gem's auto-paging sends the next page with range_start and after together, which WorkOS refuses
      # (400, observed on the live API, .dev/decisions.md D-70); TwerkOS answers the same. Page by `after` alone instead.
      paging = fails(WorkOS::InvalidRequestError) { workos.events.list_events(events: %w[user.created organization.created], range_start: start, limit: 1).auto_paging_each.to_a }
      evidence["auto_paging_with_range_start"] = [paging.http_status, paging.message]
      events = first.data.dup
      after = first.list_metadata["after"]
      while after
        page = workos.events.list_events(events: %w[user.created organization.created], after: after, limit: 100)
        break if page.data.empty?
        events.concat(page.data)
        after = page.list_metadata["after"]
      end
      ids = ->(e) { e.data.is_a?(Hash) ? (e.data[:id] || e.data["id"]) : e.data.id }
      mine = events.select { |e| [u.id, o.id].include?(ids[e]) }
      expect(mine.map(&:event)).to eq(%w[user.created organization.created])
      100.times { break if receiver.got.length >= 2; sleep 0.2 }
      expect(receiver.got.length).to eq(2)
      verified = receiver.got.map do |d|
        sig = d["headers"]["workos-signature"]
        event = workos.webhooks.verify_event(payload: d["body"], sig_header: sig, secret: ep.secret)
        expect { workos.webhooks.verify_event(payload: d["body"], sig_header: sig, secret: "wrong-secret") }.to raise_error(WorkOS::SignatureVerificationError)
        expect { workos.webhooks.verify_event(payload: d["body"].sub('"object"', '"0bject"'), sig_header: sig, secret: ep.secret) }.to raise_error(WorkOS::SignatureVerificationError)
        event["event"]
      end
      expect(verified).to eq(%w[user.created organization.created])
      evidence.update("events" => mine.map(&:id), "verified" => verified, "signature_header" => receiver.got[0]["headers"]["workos-signature"].sub(/t=(\d+)/) { "t=<#{$1.length} digits>" }.sub(/v1=(\h+)/) { "v1=<#{$1.length} hex>" })
    ensure
      workos.webhooks.delete_webhook_endpoint(id: ep.id)
      receiver.close
    end
  end

  it "portal link and unsupported intents", id_name: "k3_portal_link_and_unsupported" do
    o = workos.organizations.create_organization(name: "Rb portal #{tag}")
    link = workos.admin_portal.generate_link(organization: o.id, intent: "sso").link
    expect(link).to start_with("#{ENVD["origin"]}/portal/launch/")
    expect(workos.admin_portal.generate_link(organization: o.id, intent: "dsync").link).to start_with("#{ENVD["origin"]}/portal/launch/")
    unsupported = fails(WorkOS::APIError) { workos.admin_portal.generate_link(organization: o.id, intent: "audit_logs") }
    expect([unsupported.http_status, unsupported.code]).to eq([501, "unsupported_operation"])
    dsync = fails(WorkOS::NotFoundError) { workos.directory_sync.list_users_for_directory(directory_id: "directory_x") }
    expect([dsync.http_status, dsync.code]).to eq([404, "entity_not_found"])
    evidence.update("link_host" => link.split("/portal/").first, "unsupported" => [unsupported.code, dsync.code])
  end
end
