package io.phasetwo.keycloak.workos.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.Test;

class DomainNamesTest {
  @Test
  void acceptsOwnableDomains() {
    assertThat(DomainNames.problem("acme.com"), nullValue());
    assertThat(DomainNames.problem(" Sub.Acme.co.uk. "), nullValue());
    assertThat(DomainNames.problem("example.com"), nullValue());
    assertThat(DomainNames.normalize(" Sub.Acme.co.uk. "), is("sub.acme.co.uk"));
  }

  @Test
  void rejectsSyntax() {
    assertThat(DomainNames.problem("not a domain"), is("invalid_domain"));
    assertThat(DomainNames.problem("acme"), is("invalid_domain"));
    assertThat(DomainNames.problem("-acme.com"), is("invalid_domain"));
    assertThat(DomainNames.problem("acme..com"), is("invalid_domain"));
    assertThat(DomainNames.problem("https://acme.com"), is("invalid_domain"));
    assertThat(DomainNames.problem(""), is("invalid_domain"));
    assertThat(DomainNames.problem(null), is("invalid_domain"));
  }

  @Test
  void rejectsReservedTopLevelDomains() {
    for (String d :
        new String[] {"acme.example", "acme.test", "x.invalid", "a.localhost", "a.local"})
      assertThat(d, DomainNames.problem(d), is("reserved_domain"));
  }

  @Test
  void rejectsPublicSuffixes() {
    assertThat(DomainNames.problem("co.uk"), is("public_suffix"));
    assertThat(DomainNames.problem("com"), is("invalid_domain"));
    assertThat(DomainNames.problem("github.io"), is("public_suffix"));
    assertThat(DomainNames.problem("acme.notarealtld"), is("public_suffix"));
  }

  @Test
  void rejectsConsumerDomains() {
    assertThat(DomainNames.problem("gmail.com"), is("consumer_domain"));
    assertThat(DomainNames.problem("Outlook.com"), is("consumer_domain"));
    assertThat(
        DomainNames.message("consumer_domain"),
        is("Consumer email domains cannot be added to an organization"));
  }
}
