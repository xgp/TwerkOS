package io.phasetwo.keycloak.workos.scim;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.phasetwo.keycloak.workos.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link ScimPatch} on the requests Okta and Entra ID sent to WorkOS (Phase 0.8, read from {@code
 * .dev/captures/dsync/}), and on the formats of their documentation that the captures do not show.
 */
class ScimPatchTest {
  static final String ENTERPRISE = ScimPatch.ENTERPRISE_USER;

  /** The body of the captured request whose step starts with {@code step} ({@code n}th match). */
  @SuppressWarnings("unchecked")
  static Map<String, Object> captured(String file, String step, int n) throws Exception {
    Map<String, Object> capture =
        Json.read(Files.readString(Path.of("..", ".dev", "captures", "dsync", file)));
    int seen = 0;
    for (Object r : (List<Object>) capture.get("requests")) {
      Map<String, Object> req = (Map<String, Object>) r;
      if (((String) req.get("step")).startsWith(step) && seen++ == n) {
        return (Map<String, Object>) req.get("body");
      }
    }
    throw new AssertionError("No captured request: " + step);
  }

  static Map<String, Object> okta(String step) throws Exception {
    return captured("okta-to-workos.json", step, 0);
  }

  static Map<String, Object> entra(String step) throws Exception {
    return captured("entra-to-workos.json", step, 0);
  }

  static Map<String, Object> patch(Object... ops) {
    return Json.read(
        Json.write(Map.of("schemas", List.of(ScimPatch.PATCH_OP), "Operations", List.of(ops))));
  }

  static Map<String, Object> op(String op, String path, Object value) {
    Map<String, Object> m = new java.util.LinkedHashMap<>();
    m.put("op", op);
    if (path != null) m.put("path", path);
    m.put("value", value);
    return m;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map(Object o) {
    return (Map<String, Object>) o;
  }

  @SuppressWarnings("unchecked")
  static List<Object> list(Object o) {
    return (List<Object>) o;
  }

  static Map<String, Object> user() {
    return Json.read(
        """
        {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"ann@acme.test",
         "name":{"givenName":"Ann","familyName":"Lee"},"displayName":"Ann Lee","active":true,
         "emails":[{"primary":true,"type":"work","value":"ann@acme.test"},
                   {"primary":false,"type":"home","value":"ann@home.test"}]}
        """);
  }

  // ---- Okta (captured)

  @Test
  void oktasPutKeepsTheProfileAndDropsWhatItEchoes() throws Exception {
    Map<String, Object> raw = ScimPatch.replacement(okta("change title"));
    assertThat(raw, not(hasKey("id")));
    assertThat(raw, not(hasKey("meta")));
    assertThat(raw, not(hasKey("groups")));
    assertThat(raw, hasEntry("title", "SCIM Capture QA"));
    assertThat(raw, hasEntry("externalId", "00u19icxvnnwuc1GY698"));
    assertThat(ScimPatch.active(raw), is(true));
  }

  @Test
  void oktasPathlessReplaceDeactivates() throws Exception {
    Map<String, Object> raw = ScimPatch.replacement(okta("assign user"));
    Map<String, Object> out = ScimPatch.apply(raw, okta("remove user from the assigned group"));
    assertThat(out.get("active"), is(false));
    assertThat(ScimPatch.active(out), is(false));
    assertThat(out.get("userName"), is("kc-wizard-test@acme.test"));
    assertThat(map(out.get("name")).get("givenName"), is("KC Wizard"));
    // the resource given is not changed
    assertThat(raw.get("active"), is(true));
  }

  @Test
  void oktasGroupRenameIgnoresTheIdItSends() throws Exception {
    Map<String, Object> group = ScimPatch.replacement(okta("push group (Push Groups"));
    Map<String, Object> out = ScimPatch.apply(group, okta("rename group"));
    assertThat(out.get("displayName"), is("SCIM Capture Platform"));
    assertThat(out, not(hasKey("id")));
    // sent twice: the same result
    assertThat(ScimPatch.apply(out, okta("rename group")), is(out));
  }

  @Test
  void oktasMemberAddDoesNotRepeatAMember() throws Exception {
    Map<String, Object> group = ScimPatch.replacement(okta("push group (Push Groups"));
    Map<String, Object> out = ScimPatch.apply(group, okta("push group membership"));
    assertThat(list(out.get("members")), hasSize(1));
    assertThat(
        map(list(out.get("members")).get(0)).get("value"),
        is("scim_user_01MA2GY2PEQCB1KYSN8PCA2TGP"));
  }

  // ---- Entra ID (captured)

  @Test
  void entrasCapitalisedOperationsAndEnterprisePath() throws Exception {
    Map<String, Object> raw = ScimPatch.replacement(entra("same, after remapping"));
    assertThat(raw, not(hasKey("meta")));
    Map<String, Object> out = ScimPatch.apply(raw, entra("set jobTitle and department"));
    assertThat(out.get("title"), is("SCIM Capture QA"));
    assertThat(map(out.get(ENTERPRISE)).get("department"), is("Engineering"));
    // the extension was already declared: not declared twice
    assertThat(list(out.get("schemas")), hasSize(2));
  }

  @Test
  void entrasStringBooleansAreBooleans() throws Exception {
    Map<String, Object> raw = ScimPatch.replacement(entra("same, after remapping"));
    Map<String, Object> off = ScimPatch.apply(raw, entra("remove the user's app assignment"));
    assertThat(off.get("active"), is(false));
    Map<String, Object> on = ScimPatch.apply(off, entra("group on demand: Alice back in scope"));
    assertThat(on.get("active"), is(true));
    assertThat(ScimPatch.bool("False"), is(false));
    assertThat(ScimPatch.bool("TRUE"), is(true));
    assertThat(ScimPatch.bool("yes"), is("yes"));
  }

  @Test
  void entraAddsOneMemberPerPatch() throws Exception {
    Map<String, Object> group = ScimPatch.replacement(entra("group on demand (scope"));
    Map<String, Object> out =
        ScimPatch.apply(group, captured("entra-to-workos.json", "group on demand: one member", 0));
    out = ScimPatch.apply(out, captured("entra-to-workos.json", "group on demand: one member", 1));
    assertThat(list(out.get("members")), hasSize(2));
    // Entra ID's removal: path members with the member in the value
    out =
        ScimPatch.apply(
            out,
            patch(
                op(
                    "Remove",
                    "members",
                    List.of(Map.of("value", "scim_user_01MA2J26D9EN2ZS7CAC2W3PBYZ")))));
    assertThat(list(out.get("members")), hasSize(1));
    assertThat(
        map(list(out.get("members")).get(0)).get("value"),
        is("scim_user_01MA2J99FM317YRVJFBASB7G9M"));
  }

  // ---- documented formats

  @Test
  void valueFiltersFindChangeAndCreate() {
    Map<String, Object> out =
        ScimPatch.apply(
            user(), patch(op("Replace", "emails[type eq \"work\"].value", "ann@new.test")));
    assertThat(map(list(out.get("emails")).get(0)).get("value"), is("ann@new.test"));
    assertThat(map(list(out.get("emails")).get(1)).get("value"), is("ann@home.test"));

    // no match, and the filter is made of eq tests: the element is created (Entra ID's first email)
    Map<String, Object> none = Json.read("{\"userName\":\"bo@acme.test\"}");
    out =
        ScimPatch.apply(
            none,
            patch(
                op("Add", "emails[type eq \"work\"].value", "bo@acme.test"),
                op("Replace", "emails[type eq \"work\"].primary", "True"),
                op("Add", "phoneNumbers[type eq \"mobile\"].value", "+1 555 0100")));
    assertThat(list(out.get("emails")), hasSize(1));
    assertThat(map(list(out.get("emails")).get(0)), hasEntry("type", "work"));
    assertThat(map(list(out.get("emails")).get(0)), hasEntry("value", "bo@acme.test"));
    assertThat(map(list(out.get("emails")).get(0)), hasEntry("primary", true));
    assertThat(map(list(out.get("phoneNumbers")).get(0)), hasEntry("type", "mobile"));

    // and, or, not, pr, quoted values with brackets
    out =
        ScimPatch.apply(
            user(),
            patch(
                op(
                    "replace",
                    "emails[(type eq \"home\" or type eq \"other\") and value pr].display",
                    "Home [x]"),
                op("remove", "emails[not (primary eq true)].primary", null)));
    assertThat(map(list(out.get("emails")).get(1)), hasEntry("display", "Home [x]"));
    assertThat(map(list(out.get("emails")).get(1)), not(hasKey("primary")));
    assertThat(map(list(out.get("emails")).get(0)), hasEntry("primary", true));

    // remove by filter; the last one takes the attribute with it
    out = ScimPatch.apply(user(), patch(op("remove", "emails[type eq \"WORK\"]", null)));
    assertThat(list(out.get("emails")), hasSize(1));
    out = ScimPatch.apply(out, patch(op("remove", "emails[value ew \"home.test\"]", null)));
    assertThat(out, not(hasKey("emails")));
    // Okta's group member removal
    Map<String, Object> group =
        Json.read("{\"displayName\":\"G\",\"members\":[{\"value\":\"a\"},{\"value\":\"b\"}]}");
    out = ScimPatch.apply(group, patch(op("remove", "members[value eq \"a\"]", null)));
    assertThat(list(out.get("members")), hasSize(1));
    // removing what is not there changes nothing
    assertThat(ScimPatch.apply(out, patch(op("remove", "members[value eq \"z\"]", null))), is(out));
    assertThat(ScimPatch.apply(out, patch(op("remove", "nickName", null))), is(out));
  }

  @Test
  void urnPathsAndTheEnterpriseExtension() {
    Map<String, Object> out =
        ScimPatch.apply(
            user(),
            patch(
                op("add", ENTERPRISE + ":employeeNumber", "701984"),
                op("add", ENTERPRISE + ":manager", "26118915-6090-4610-87e4-49d8ca9f808d"),
                op("replace", "urn:ietf:params:scim:schemas:core:2.0:User:displayName", "A. Lee"),
                op("replace", "urn:ietf:params:scim:schemas:core:2.0:User:name.familyName", "Li")));
    Map<String, Object> ext = map(out.get(ENTERPRISE));
    assertThat(ext.get("employeeNumber"), is("701984"));
    // Entra ID's bare manager id becomes the schema's {value}
    assertThat(map(ext.get("manager")).get("value"), is("26118915-6090-4610-87e4-49d8ca9f808d"));
    assertThat(list(out.get("schemas")), hasItem(ENTERPRISE));
    assertThat(out.get("displayName"), is("A. Lee"));
    assertThat(map(out.get("name")), hasEntry("familyName", "Li"));
    assertThat(map(out.get("name")), hasEntry("givenName", "Ann"));

    // the extension as one object, pathless or by its URN; the URN in another case
    out =
        ScimPatch.apply(
            out,
            patch(
                op("replace", null, Map.of(ENTERPRISE, Map.of("department", "Sales"))),
                op(
                    "add",
                    ENTERPRISE.toUpperCase(),
                    Map.of("costCenter", "4130", "manager", Map.of("value", "m2")))));
    ext = map(out.get(ENTERPRISE));
    assertThat(ext.get("department"), is("Sales"));
    assertThat(ext.get("costCenter"), is("4130"));
    assertThat(map(ext.get("manager")).get("value"), is("m2"));
    assertThat(ext.get("employeeNumber"), is("701984"));

    // removing every attribute of the extension removes the extension
    out =
        ScimPatch.apply(
            out,
            patch(
                op("remove", ENTERPRISE + ":department", null),
                op("remove", ENTERPRISE + ":costCenter", null),
                op("remove", ENTERPRISE + ":employeeNumber", null),
                op("remove", ENTERPRISE + ":manager.value", null)));
    assertThat(out, not(hasKey(ENTERPRISE)));
  }

  @Test
  void complexAndMultiValuedAttributes() {
    // replace of a complex attribute keeps the sub-attributes it does not name
    Map<String, Object> out =
        ScimPatch.apply(user(), patch(op("replace", "name", Map.of("givenName", "Anne"))));
    assertThat(map(out.get("name")), hasEntry("givenName", "Anne"));
    assertThat(map(out.get("name")), hasEntry("familyName", "Lee"));
    // pathless, with a nested object, does the same
    out =
        ScimPatch.apply(
            out, patch(op("Replace", null, Map.of("name", Map.of("familyName", "Ma")))));
    assertThat(map(out.get("name")), hasEntry("givenName", "Anne"));
    assertThat(map(out.get("name")), hasEntry("familyName", "Ma"));

    // add to a multi-valued attribute appends; a new primary is the only one
    out =
        ScimPatch.apply(
            user(),
            patch(
                op(
                    "add",
                    "emails",
                    List.of(Map.of("type", "other", "value", "a@x.test", "primary", "True")))));
    List<Object> emails = list(out.get("emails"));
    assertThat(emails, hasSize(3));
    assertThat(map(emails.get(2)), hasEntry("primary", true));
    assertThat(map(emails.get(0)), hasEntry("primary", false));
    // replace without a filter replaces them all
    out =
        ScimPatch.apply(
            out, patch(op("replace", "emails", List.of(Map.of("value", "only@x.test")))));
    assertThat(list(out.get("emails")), hasSize(1));

    // attribute names match without regard to case; the stored key keeps its spelling
    out =
        ScimPatch.apply(user(), patch(op("REPLACE", "DisplayName", "X"), op("add", "Title", "Y")));
    assertThat(out.get("displayName"), is("X"));
    assertThat(out, not(hasKey("DisplayName")));
    assertThat(out.get("Title"), is("Y"));
  }

  @Test
  void refusals() {
    Map<String, Object> raw = user();
    assertThat(
        scimType(() -> ScimPatch.apply(raw, Map.of("schemas", List.of()))), is("invalidSyntax"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(op("move", "title", "x")))), is("invalidSyntax"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(Map.of("op", "add", "path", "title")))),
        is("invalidValue"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(op("remove", null, null)))), is("noTarget"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(op("replace", null, "x")))), is("invalidValue"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(op("replace", "id", "x")))), is("mutability"));
    assertThat(
        scimType(() -> ScimPatch.apply(raw, patch(op("replace", "meta.created", "x")))),
        is("mutability"));
    for (String path :
        List.of(
            "emails[type eq \"work\"",
            "emails[type eq]",
            "emails[type xx \"work\"]",
            "emails[type eq \"work].value",
            "emails[type eq \"work\"]value",
            "name..givenName",
            ".title",
            "urn:ietf:params:scim:schemas:core:2.0:User")) {
      assertThat(
          path,
          scimType(() -> ScimPatch.apply(raw, patch(op("replace", path, "x")))),
          is("invalidPath"));
    }
    // no element matches a filter that does not say how to make one
    assertThat(
        scimType(
            () -> ScimPatch.apply(raw, patch(op("replace", "emails[value co \"zzz\"].type", "x")))),
        is("noTarget"));

    // all or nothing: a failing second operation leaves the resource as it was
    Map<String, Object> before = Json.read(Json.write(raw));
    assertThrows(
        ScimPatch.Invalid.class,
        () -> ScimPatch.apply(raw, patch(op("replace", "title", "x"), op("replace", "id", "y"))));
    assertThat(raw, is(before));
    assertThat(raw.get("title"), nullValue());
  }

  @Test
  void operationsReadTheOpWithoutRegardToCase() {
    List<ScimPatch.Operation> ops =
        ScimPatch.operations(patch(op("Add", " title ", "x"), op("REMOVE", "nickName", null)));
    assertThat(
        ops.stream().map(ScimPatch.Operation::op).toList(),
        contains(ScimPatch.Op.ADD, ScimPatch.Op.REMOVE));
    assertThat(ops.get(0).path(), is("title"));
  }

  static String scimType(Runnable r) {
    return assertThrows(ScimPatch.Invalid.class, r::run).scimType();
  }
}
