package com.github.tvbox.osc.data;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

public class AppDataManagerRestoreTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void deleteSqliteSidecarsRemovesWalShmJournalAndKeepsDb() throws IOException {
        File db = tmp.newFile("tvbox.v3.db");
        File wal = tmp.newFile("tvbox.v3.db-wal");
        File shm = tmp.newFile("tvbox.v3.db-shm");
        File journal = tmp.newFile("tvbox.v3.db-journal");

        AppDataManager.deleteSqliteSidecars(db);

        assertTrue(db.exists());
        assertFalse(wal.exists());
        assertFalse(shm.exists());
        assertFalse(journal.exists());
    }
}
