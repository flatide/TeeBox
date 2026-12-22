package com.flatide.teebox;

import java.security.SecureRandom;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * In-memory session manager for the admin UI, backed by a {@link UserStore} (multi-user roster +
 * password hashes). Sessions carry the authenticated username and role and expire after a
 * configurable period of inactivity (default 8 hours).
 *
 * <p>Login is required only when a roster exists ({@link UserStore#hasRoster()}); with no roster the
 * UI stays open (the historical open-by-default posture). Passwords are set on <i>first login</i>:
 * a roster user with no stored credential has the password they type recorded and hashed.
 */
public class AdminSessionManager {
    private static final long DEFAULT_SESSION_TIMEOUT_MS = TimeUnit.HOURS.toMillis(8);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** An authenticated admin-UI session. */
    public static class Session {
        public final String username;
        public final String role;
        final long expiry;

        Session(String username, String role, long expiry) {
            this.username = username;
            this.role = role;
            this.expiry = expiry;
        }

        public boolean isAdmin() {
            return UserStore.ROLE_ADMIN.equals(role);
        }

        public boolean isMonitor() {
            return UserStore.ROLE_MONITOR.equals(role);
        }
    }

    private final UserStore userStore;
    private final long sessionTimeoutMs;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<String, Session>();

    public AdminSessionManager(UserStore userStore) {
        this(userStore, DEFAULT_SESSION_TIMEOUT_MS);
    }

    public AdminSessionManager(UserStore userStore, long sessionTimeoutMs) {
        this(userStore, sessionTimeoutMs, System::currentTimeMillis);
    }

    /** The supplied clock measures time in milliseconds. */
    public AdminSessionManager(UserStore userStore, long sessionTimeoutMs, LongSupplier clock) {
        this.userStore = userStore;
        this.sessionTimeoutMs = sessionTimeoutMs;
        this.clock = clock;
    }

    long cookieMaxAgeSeconds() {
        return TimeUnit.MILLISECONDS.toSeconds(sessionTimeoutMs);
    }

    /** Returns true if login is required (a user roster exists). */
    public boolean isLoginRequired() {
        return userStore.hasRoster();
    }

    /**
     * Authenticate and return a session token, or null if invalid.
     *
     * <p>The user must exist in the roster. If they have no stored credential yet, this is their
     * first login — the supplied password is hashed and stored, and a session is issued. Otherwise
     * the password is verified against the stored hash.
     */
    public String login(String user, String password) {
        if (!isLoginRequired()) {
            return null;
        }
        if (user == null || password == null || password.length() == 0) {
            return null;
        }
        UserStore.User found = userStore.findUser(user);
        if (found == null) {
            return null;
        }
        // First login provisions the typed password atomically (check-and-set in one UserStore
        // lock): of two concurrent first logins, exactly one provisions — the other falls through
        // to verify and fails unless it raced with the same password. Throws (-> login refused)
        // while credentials.json is corrupt: fail-closed, no re-provisioning over lost hashes.
        boolean provisioned;
        try {
            provisioned = userStore.provisionPasswordIfAbsent(found.username, password);
        } catch (IllegalStateException e) {
            TeeBoxLog.warn("AdminUI", "Login refused for '" + found.username + "': " + e.getMessage());
            return null;
        }
        if (provisioned) {
            TeeBoxLog.info("AdminUI", "First login: password set for user '" + found.username + "'");
        } else if (!userStore.verifyPassword(found.username, password)) {
            return null;
        }
        String token = generateToken();
        sessions.put(token, new Session(found.username, found.role, clock.getAsLong() + sessionTimeoutMs));
        return token;
    }

    /** Invalidate a session. */
    public void logout(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    /**
     * Resolve a live session and restart its idle timeout, or return null. Revalidates against the
     * CURRENT roster on every resolution (cheap — the roster read is mtime-cached): a user removed
     * from users.json by hand loses their session on the next request instead of riding out the 8h
     * window, and a hand-edited role change takes effect immediately. UI-driven changes already
     * invalidate sessions explicitly; this covers the documented hand-edit path.
     */
    public Session getSession(String token) {
        return getSession(token, true);
    }

    /** Background polls still check expiry and the current roster, without extending the session. */
    Session getSession(String token, boolean renew) {
        if (token == null) {
            return null;
        }
        // Serialize renewals with logout and revocation so a late request cannot restore a token.
        return sessions.computeIfPresent(token, (key, session) -> {
            long now = clock.getAsLong();
            if (now >= session.expiry) {
                return null;
            }
            UserStore.User current = userStore.findUser(session.username);
            if (current == null) {
                return null;
            }
            if (!renew && current.role.equals(session.role)) {
                return session;
            }
            return new Session(session.username, current.role, renew ? now + sessionTimeoutMs : session.expiry);
        });
    }

    /** Check validity without counting the check as user activity. */
    public boolean isValidSession(String token) {
        return getSession(token, false) != null;
    }

    /**
     * Invalidate every live session belonging to a username. Called when an admin deletes a user,
     * changes their role, or resets their password — without this, a deleted user's cookie would
     * stay valid for up to the session timeout, and a role change would not take effect until then.
     */
    public void invalidateUser(String username) {
        invalidateUserExcept(username, null);
    }

    /** invalidateUser, but keep one token alive — used by self-service password change so the
     *  user's other sessions die while the session that changed the password survives. */
    public void invalidateUserExcept(String username, String keepToken) {
        if (username == null) {
            return;
        }
        Iterator<Map.Entry<String, Session>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Session> entry = it.next();
            if (username.equals(entry.getValue().username) && !entry.getKey().equals(keepToken)) {
                it.remove();
            }
        }
    }

    /** Remove expired sessions (called periodically). */
    public void cleanExpired() {
        long now = clock.getAsLong();
        sessions.forEach((token, session) -> {
            if (now >= session.expiry) {
                sessions.remove(token, session); // skip a session renewed since the scan read it
            }
        });
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
