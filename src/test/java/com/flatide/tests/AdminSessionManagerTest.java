package com.flatide.tests;

import com.flatide.teebox.AdminSessionManager;
import com.flatide.teebox.UserStore;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class AdminSessionManagerTest {

    private File newDataDir() throws Exception {
        return Files.createTempDirectory("teebox-session-test").toFile();
    }

    private UserStore rosterStore(String json) throws Exception {
        File dataDir = newDataDir();
        File usersDir = new File(dataDir, "users");
        usersDir.mkdirs();
        Writer w = new OutputStreamWriter(new FileOutputStream(new File(usersDir, "users.json")), "UTF-8");
        try {
            w.write(json);
        } finally {
            w.close();
        }
        return new UserStore(dataDir);
    }

    @Test
    public void openModeWhenNoRoster() throws Exception {
        UserStore store = new UserStore(newDataDir());
        AdminSessionManager mgr = new AdminSessionManager(store);
        Assert.assertFalse(mgr.isLoginRequired());
        Assert.assertNull(mgr.login("anyone", "whatever"));
    }

    @Test
    public void firstLoginSetsPasswordThenEnforces() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        AdminSessionManager mgr = new AdminSessionManager(store);
        Assert.assertTrue(mgr.isLoginRequired());

        // First login: the entered password is registered.
        String token = mgr.login("alice", "chosen-pass");
        Assert.assertNotNull(token);
        Assert.assertTrue(store.hasPassword("alice"));

        AdminSessionManager.Session session = mgr.getSession(token);
        Assert.assertNotNull(session);
        Assert.assertEquals("alice", session.username);
        Assert.assertEquals(UserStore.ROLE_USER, session.role);
        Assert.assertFalse(session.isAdmin());

        // Subsequent login must match the registered password.
        Assert.assertNull(mgr.login("alice", "wrong"));
        Assert.assertNotNull(mgr.login("alice", "chosen-pass"));
    }

    @Test
    public void adminRoleReflectedInSession() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"boss\",\"role\":\"admin\"}]");
        AdminSessionManager mgr = new AdminSessionManager(store);
        String token = mgr.login("boss", "pw");
        AdminSessionManager.Session session = mgr.getSession(token);
        Assert.assertTrue(session.isAdmin());
        Assert.assertEquals(UserStore.ROLE_ADMIN, session.role);
    }

    @Test
    public void unknownUserRejected() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        AdminSessionManager mgr = new AdminSessionManager(store);
        Assert.assertNull(mgr.login("mallory", "pw"));
    }

    @Test
    public void logoutInvalidatesSession() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        AdminSessionManager mgr = new AdminSessionManager(store);
        String token = mgr.login("alice", "pw");
        Assert.assertTrue(mgr.isValidSession(token));
        mgr.logout(token);
        Assert.assertFalse(mgr.isValidSession(token));
        Assert.assertNull(mgr.getSession(token));
    }

    @Test
    public void expiredSessionRejected() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        AtomicLong now = new AtomicLong();
        AdminSessionManager mgr = new AdminSessionManager(store, 1000L, now::get);
        String token = mgr.login("alice", "pw");
        Assert.assertNotNull(token);
        now.set(1001L);
        Assert.assertNull(mgr.getSession(token));
        Assert.assertFalse(mgr.isValidSession(token));
    }

    @Test
    public void eachUseExtendsOnlyTheActiveSessionByAnotherEightHours() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        long hour = TimeUnit.HOURS.toMillis(1);
        AtomicLong now = new AtomicLong();
        AdminSessionManager mgr = new AdminSessionManager(store, 8 * hour, now::get);
        String active = mgr.login("alice", "pw");
        String idle = mgr.login("alice", "pw");
        now.set(7 * hour);
        Assert.assertNotNull(mgr.getSession(active));
        Assert.assertTrue(mgr.isValidSession(idle));
        now.set(8 * hour);
        mgr.cleanExpired();
        Assert.assertNull(mgr.getSession(idle));
        now.set(14 * hour);
        Assert.assertNotNull(mgr.getSession(active));
        now.set(22 * hour - 1);
        Assert.assertTrue(mgr.isValidSession(active));
        now.incrementAndGet();
        Assert.assertNull("no renewal at the idle deadline", mgr.getSession(active));
    }

    @Test
    public void backgroundChecksDoNotExtendTheDeadlineEvenWhenTheRoleChanges() throws Exception {
        UserStore store = rosterStore("[{\"username\":\"alice\",\"role\":\"user\"}]");
        AtomicLong now = new AtomicLong();
        AdminSessionManager mgr = new AdminSessionManager(store, 1000L, now::get);
        String token = mgr.login("alice", "pw");
        now.set(900L);
        store.setRole("alice", UserStore.ROLE_MONITOR);
        Assert.assertTrue(mgr.isValidSession(token));
        now.set(1000L);
        Assert.assertFalse(mgr.isValidSession(token));
        Assert.assertNull(mgr.getSession(token));
    }
}
