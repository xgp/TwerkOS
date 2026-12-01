package io.phasetwo.keycloak.workos.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A minimal SMTP server for container tests: accepts every message (no TLS, no auth) and keeps it.
 * The Keycloak container reaches it at {@code host.testcontainers.internal:<port>}.
 */
public final class SmtpStub implements AutoCloseable {
  /** One received message: the envelope recipients and the raw data. */
  public record Mail(List<String> to, String data) {
    public boolean isTo(String address) {
      return to.stream().anyMatch(t -> t.equalsIgnoreCase(address));
    }
  }

  private final ServerSocket server;
  private final List<Mail> mails = new CopyOnWriteArrayList<>();
  private final Thread thread;

  public SmtpStub() throws IOException {
    server = new ServerSocket(0);
    thread = new Thread(this::run, "smtp-stub");
    thread.setDaemon(true);
    thread.start();
  }

  public int port() {
    return server.getLocalPort();
  }

  public List<Mail> mails() {
    return mails;
  }

  private void run() {
    while (!server.isClosed()) {
      try (Socket s = server.accept()) {
        session(s);
      } catch (IOException e) {
        // closed, or a client went away
      }
    }
  }

  private void session(Socket s) throws IOException {
    BufferedReader in =
        new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
    OutputStream out = s.getOutputStream();
    reply(out, "220 stub");
    List<String> to = new CopyOnWriteArrayList<>();
    String line;
    while ((line = in.readLine()) != null) {
      String u = line.toUpperCase();
      if (u.startsWith("EHLO") || u.startsWith("HELO")) reply(out, "250 stub");
      else if (u.startsWith("MAIL FROM")) {
        to.clear();
        reply(out, "250 ok");
      } else if (u.startsWith("RCPT TO")) {
        to.add(line.substring(line.indexOf('<') + 1, line.lastIndexOf('>')));
        reply(out, "250 ok");
      } else if (u.startsWith("DATA")) {
        reply(out, "354 go");
        StringBuilder data = new StringBuilder();
        String d;
        while ((d = in.readLine()) != null && !d.equals(".")) data.append(d).append('\n');
        mails.add(new Mail(List.copyOf(to), data.toString()));
        reply(out, "250 queued");
      } else if (u.startsWith("QUIT")) {
        reply(out, "221 bye");
        return;
      } else reply(out, "250 ok");
    }
  }

  private static void reply(OutputStream out, String line) throws IOException {
    out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  @Override
  public void close() throws IOException {
    server.close();
  }
}
