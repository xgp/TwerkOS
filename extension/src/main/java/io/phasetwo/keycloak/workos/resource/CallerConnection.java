package io.phasetwo.keycloak.workos.resource;

import org.keycloak.common.ClientConnection;

/**
 * The client connection used for brute-force accounting. The caller-supplied {@code ip_address}
 * is used only on requests authenticated with the environment API key; otherwise the socket peer.
 */
record CallerConnection(ClientConnection actual, String forwardedIp) implements ClientConnection {
  @Override
  public String getRemoteAddr() {
    return forwardedIp != null ? forwardedIp : actual.getRemoteAddr();
  }

  @Override
  public String getRemoteHost() {
    return forwardedIp != null ? forwardedIp : actual.getRemoteHost();
  }

  @Override
  public int getRemotePort() {
    return actual.getRemotePort();
  }

  @Override
  public String getLocalAddr() {
    return actual.getLocalAddr();
  }

  @Override
  public int getLocalPort() {
    return actual.getLocalPort();
  }
}
