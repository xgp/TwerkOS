package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.resource.WorkOSResourceProviderFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.jbosslog.JBossLog;
import org.keycloak.models.AbstractKeycloakTransaction;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.KeycloakSessionTask;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.services.resource.RealmResourceProvider;

/**
 * Work that must not run on the request thread before commit: email and other side effects.
 *
 * <p>{@link #afterCommit} queues a job on the transaction of the current request. If the request
 * commits, the job is handed to the extension's executor and runs in its own session and
 * transaction; if the request rolls back, the job is dropped. Jobs capture IDs, never model objects:
 * the session that made them is closed by the time they run.
 */
@JBossLog
public final class Background {
  private static final String TX_ATTR = Background.class.getName() + ".tx";

  private Background() {}

  /** The executor owned by the extension's resource factory (created in init, shut down in close). */
  public static ScheduledExecutorService executor(KeycloakSessionFactory factory) {
    return ((WorkOSResourceProviderFactory)
            factory.getProviderFactory(RealmResourceProvider.class, WorkOS.PROVIDER_ID))
        .executor();
  }

  /** Runs {@code job} in a new session and transaction after the current request commits. */
  public static void afterCommit(KeycloakSession session, KeycloakSessionTask job) {
    afterCommit(session, 0, job);
  }

  /** As {@link #afterCommit(KeycloakSession, KeycloakSessionTask)}, {@code delayMs} after the commit. */
  public static void afterCommit(KeycloakSession session, long delayMs, KeycloakSessionTask job) {
    AfterCommit tx = (AfterCommit) session.getAttribute(TX_ATTR);
    if (tx == null) {
      tx = new AfterCommit(session.getKeycloakSessionFactory());
      session.setAttribute(TX_ATTR, tx);
      session.getTransactionManager().enlistAfterCompletion(tx);
    }
    tx.add(delayMs, job);
  }

  /** Runs {@code job} on the executor in its own session and transaction; failures are logged. */
  public static void run(KeycloakSessionFactory factory, long delayMs, KeycloakSessionTask job) {
    executor(factory)
        .schedule(
            () -> {
              try {
                KeycloakModelUtils.runJobInTransaction(factory, job);
              } catch (Throwable e) {
                log.warn("Background job failed", e);
              }
            },
            delayMs,
            TimeUnit.MILLISECONDS);
  }

  private static final class AfterCommit extends AbstractKeycloakTransaction {
    private record Job(long delayMs, KeycloakSessionTask task) {}

    private final KeycloakSessionFactory factory;
    private final List<Job> jobs = new ArrayList<>();

    AfterCommit(KeycloakSessionFactory factory) {
      this.factory = factory;
    }

    void add(long delayMs, KeycloakSessionTask task) {
      jobs.add(new Job(delayMs, task));
    }

    @Override
    protected void commitImpl() {
      for (Job j : jobs) {
        try {
          run(factory, j.delayMs(), j.task());
        } catch (Throwable e) {
          log.warn("Could not schedule a background job", e);
        }
      }
      jobs.clear();
    }

    @Override
    protected void rollbackImpl() {
      jobs.clear();
    }
  }
}
