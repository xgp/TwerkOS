# frozen_string_literal: true

# Directory Sync (K3's directory tests) through workos 11.x: one env-d directory made in the dashboard API and
# seeded the way an IdP does it, through WorkOS's SCIM URL with the directory's bearer token.
# WorkOS adds the organization's domain last (D-128 era; the Python suite's list predates it)
DIRECTORY_KEYS = %w[object id organization_id name external_key type state created_at updated_at domain].freeze

RSpec.describe "K3 Directory Sync through workos 11.x" do
  # one directory for the whole group, as the Python suite's module fixture
  before(:context) do
    @w = WorkOS::Client.new(api_key: ENVD["apiKey"], client_id: ENVD["clientId"])
    t = format("%x%04x", (Time.now.to_f * 1000).to_i, rand(16**4))
    domain = "rbds-#{t}.example.test"
    org = @w.organizations.create_organization(name: "Rb dsync #{t}", domain_data: [{domain: domain, state: "pending"}])
    d = dashboard(:post, "/organizations/#{org.id}/directory", {name: "Rb dsync #{t}", type: "azure scim v2.0"})
    d["token"] = dashboard(:post, "/directories/#{d["id"]}/tokens")["value"]
    emails = %w[a b c].map { |x| "rbds-#{x}-#{t}@example.test" }
    ext = emails.to_h { |e| [e, SecureRandom.uuid] } # an Azure SCIM v2.0 directory takes only Entra object IDs as externalId
    scim_ids = {}
    emails.each do |e|
      status, body = scim(d, :post, "Users", {"schemas" => ["urn:ietf:params:scim:schemas:core:2.0:User"], "userName" => e, "externalId" => ext[e],
        "name" => {"givenName" => "Pia", "familyName" => "Sync"}, "emails" => [{"value" => e, "primary" => true, "type" => "work"}], "active" => true})
      raise "SCIM user #{status} #{body}" unless status == 201
      scim_ids[e] = body["id"]
      sleep 0.005
    end
    group = ->(name, xid, members) { {"schemas" => ["urn:ietf:params:scim:schemas:core:2.0:Group"], "displayName" => name, "externalId" => xid, "members" => members.map { |m| {"value" => m} }} }
    status, g1 = scim(d, :post, "Groups", group["Rb eng #{t}", "rbeng-#{t}", emails[0, 2].map { |e| scim_ids[e] }])
    raise "SCIM group #{status} #{g1}" unless status == 201
    sleep 0.005
    status, g2 = scim(d, :post, "Groups", group["Rb ops #{t}", "rbops-#{t}", [scim_ids[emails[1]]]])
    raise "SCIM group #{status} #{g2}" unless status == 201
    @ctx = {t: t, org: org, domain: domain, d: d, emails: emails, ext: ext, scim_ids: scim_ids}
  end

  after(:context) do
    @w.directory_sync.delete_directory(id: @ctx[:d]["id"]) unless @ctx.nil? || @ctx[:deleted]
  end

  let(:ds) { @w.directory_sync }
  let(:d) { @ctx[:d] }

  def ids(xs) = xs.map(&:id)

  def fails(klass = WorkOS::Error)
    yield
    raise RSpec::Expectations::ExpectationNotMetError, "expected #{klass}, nothing was raised"
  rescue klass => e
    (evidence["errors"] ||= []) << [e.class.name, e.http_status, e.code].compact
    e
  end

  # One item per page, newest first, following `before` (WorkOS's cursors here are absolute, D-101, D-102).
  def one_per_page
    out, before = [], nil
    loop do
      page = yield(limit: 1, **(before ? {before: before} : {}))
      out.concat(page.data)
      before = page.list_metadata["before"]
      return out if before.nil? || out.length > 20
    end
  end

  it "directories: list with and without domain, get, 404, the unsupported sync", id_name: "k3_directory_sync_directories" do
    org = @ctx[:org]
    one = ds.get_directory(id: d["id"])
    expect([one.state.to_s, one.organization_id, one.external_key]).to eq(["linked", org.id, d["external_key"]])
    expect([one.type.to_s, one.name, one.object]).to eq(["azure scim v2.0", "Rb dsync #{@ctx[:t]}", "directory"])
    expect(ids(ds.list_directories(organization_id: org.id).data)).to eq([d["id"]])
    expect(ids(ds.list_directories(domain: @ctx[:domain]).data)).to eq([d["id"]])
    expect(ids(ds.list_directories(domain: @ctx[:domain].upcase).data)).to eq([d["id"]])
    expect(ds.list_directories(domain: "other-#{@ctx[:domain]}").data).to eq([])
    expect(ids(ds.list_directories(search: "rb dsync #{@ctx[:t]}").data)).to eq([d["id"]])
    expect(ids(ds.list_directories(limit: 100).data)).to include(d["id"])
    status, wired = wire(:get, "/directories/#{d["id"]}")
    expect(status).to eq(200)
    expect(wired.keys).to eq(DIRECTORY_KEYS)
    nf = fails(WorkOS::NotFoundError) { ds.get_directory(id: UNKNOWN_DIR) }
    expect(nf.code).to eq("entity_not_found")
    sync = fails(WorkOS::APIError) { ds.create_directory_sync(id: d["id"]) }
    expect([sync.http_status, sync.code]).to eq([501, "unsupported_operation"])
    evidence.update("directory" => one.to_h.reject { |k, _| k.to_s == "external_key" }, "wire_keys" => wired.keys)
  end

  it "users and groups: current and deprecated methods, filters, paging, 404s, limits", id_name: "k3_directory_sync_users_and_groups" do
    t = @ctx[:t]
    ea, eb, ec = @ctx[:emails]
    users = ds.list_users_for_directory(directory_id: d["id"], limit: 100).data
    expect(users.map(&:email)).to eq([ec, eb, ea]) # newest first
    by = users.to_h { |u| [u.email, u] }
    ua = by[ea]
    expect(ua.id).to start_with("directory_user_")
    expect([ua.directory_id, ua.organization_id, ua.idp_id]).to eq([d["id"], @ctx[:org].id, @ctx[:ext][ea]])
    expect([ua.first_name, ua.last_name, ua.state.to_s, ua.custom_attributes]).to eq(["Pia", "Sync", "active", {}])
    expect(ds.get_user_for_directory(directory_id: d["id"], user_id: ua.id).to_h).to eq(ua.to_h)
    expect(ids(one_per_page { |**o| ds.list_users_for_directory(directory_id: d["id"], **o) })).to eq(ids(users))
    expect(ids(ds.list_users_for_directory(directory_id: d["id"], idp_id: @ctx[:ext][eb]).data)).to eq([by[eb].id])
    expect(ids(ds.list_users_for_directory(directory_id: d["id"], email: ec.upcase).data)).to eq([by[ec].id])
    groups = ds.list_groups_for_directory(directory_id: d["id"]).data
    expect(groups.map(&:name)).to eq(["Rb ops #{t}", "Rb eng #{t}"])
    ops, eng = groups
    expect(eng.id).to start_with("directory_group_")
    expect([eng.idp_id, eng.directory_id]).to eq(["rbeng-#{t}", d["id"]])
    expect(ds.get_group_for_directory(directory_id: d["id"], group_id: eng.id).to_h).to eq(eng.to_h)
    expect(ids(ds.list_users_for_directory(directory_id: d["id"], group: eng.id).data).sort).to eq([by[ea].id, by[eb].id].sort)
    expect(ids(ds.list_groups_for_directory(directory_id: d["id"], user: by[eb].id).data).sort).to eq([eng.id, ops.id].sort)
    expect(ds.list_groups_for_directory(directory_id: d["id"], user: by[ec].id).data).to eq([])
    expect(ids(one_per_page { |**o| ds.list_groups_for_directory(directory_id: d["id"], **o) })).to eq([ops.id, eng.id])
    # the older methods: their users carry their groups
    ub = ds.get_user(id: by[eb].id)
    expect(ub.email).to eq(eb)
    expect(ids(ub.groups).sort).to eq([eng.id, ops.id].sort)
    expect(ids(ds.list_users(directory: d["id"]).auto_paging_each.to_a)).to eq(ids(users))
    expect(ids(ds.list_users(group: eng.id).data).sort).to eq([by[ea].id, by[eb].id].sort)
    expect(ids(ds.list_groups(directory: d["id"]).data).sort).to eq([eng.id, ops.id].sort)
    expect(ids(ds.list_groups(user: by[eb].id).data).sort).to eq([eng.id, ops.id].sort)
    expect(ds.get_group(id: ops.id).to_h).to eq(ops.to_h)
    # 404s and WorkOS's 422s
    missing_user, missing_group = "directory_user_01AAAAAAAAAAAAAAAAAAAAAAAA", "directory_group_01AAAAAAAAAAAAAAAAAAAAAAAA"
    fails(WorkOS::NotFoundError) { ds.list_users_for_directory(directory_id: UNKNOWN_DIR) }
    fails(WorkOS::NotFoundError) { ds.get_user_for_directory(directory_id: d["id"], user_id: missing_user) }
    fails(WorkOS::NotFoundError) { ds.get_group_for_directory(directory_id: d["id"], group_id: missing_group) }
    fails(WorkOS::NotFoundError) { ds.get_user(id: missing_user) }
    fails(WorkOS::UnprocessableEntityError) { ds.list_users_for_directory(directory_id: d["id"], limit: 101) }
    fails(WorkOS::UnprocessableEntityError) { ds.list_users }
    evidence.update("users" => ids(users), "groups" => ids(groups), "user_keys" => ua.to_h.keys, "deprecated_user_groups" => ids(ub.groups).sort)
  end

  it "deactivation hides the user; delete removes the directory, its users and its SCIM URL", id_name: "k3_directory_sync_deactivation_and_delete" do
    ea = @ctx[:emails][0]
    ua = ds.list_users_for_directory(directory_id: d["id"], email: ea).data[0]
    # Entra ID's deactivation: a capitalised op and a string boolean
    patch = {"schemas" => ["urn:ietf:params:scim:api:messages:2.0:PatchOp"], "Operations" => [{"op" => "Replace", "path" => "active", "value" => "False"}]}
    status, body = scim(d, :patch, "Users/#{@ctx[:scim_ids][ea]}", patch)
    expect(status).to eq(200), body.to_s
    fails(WorkOS::NotFoundError) { ds.get_user_for_directory(directory_id: d["id"], user_id: ua.id) }
    expect(ids(ds.list_users_for_directory(directory_id: d["id"]).data)).not_to include(ua.id)
    expect(scim(d.merge("token" => "se_wrong"), :get, "Users?count=1")[0]).to eq(401)
    ds.delete_directory(id: d["id"])
    @ctx[:deleted] = true
    fails(WorkOS::NotFoundError) { ds.get_directory(id: d["id"]) }
    expect(ds.list_directories(organization_id: @ctx[:org].id).data).to eq([])
    fails(WorkOS::NotFoundError) { ds.list_users_for_directory(directory_id: d["id"]) }
    expect(scim(d, :get, "Users?count=1")[0]).to eq(404)
    # D-128/D-129 (newer than the Python suite's expectation): users off a verified domain are pending members;
    # a deprovisioned pending member is deleted. What is left is read through the gem and on the wire.
    members = @w.organization_membership.list_organization_memberships(organization_id: @ctx[:org].id, statuses: %w[active inactive pending], limit: 100).data
    q = "organization_id=#{@ctx[:org].id}&statuses=active&statuses=inactive&statuses=pending&limit=100"
    wired = wire(:get, "/user_management/organization_memberships?#{q}")[1]["data"]
    expect(members.map(&:id).sort).to eq(wired.map { |m| m["id"] }.sort)
    expect(members.map { |m| m.status.to_s }.sort).to eq(%w[pending pending])
    evidence["wire_memberships"] = wired.map { |m| m.slice("status", "directory_managed") }
    evidence.update("deleted" => d["id"], "member_statuses" => members.map { |m| m.status.to_s }.sort, "statuses_query_sent_by_gem" => "statuses=active&statuses=inactive&statuses=pending")
  end
end
