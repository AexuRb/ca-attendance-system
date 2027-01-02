package com.ca.attendance.maintenance;

import com.ca.attendance.settings.WebSettingsStore;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import static org.mockito.Mockito.*;

class LogRetentionTest {
    final WebSettingsStore settings = mock(WebSettingsStore.class);
    final BackupService backups = mock(BackupService.class);
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    final TransactionStatus status = mock(TransactionStatus.class);
    final WebMaintenance maintenance = new WebMaintenance(settings,new WebOperationGate(),null,jdbc,backups,null,
            Clock.systemUTC(),new TransactionTemplate(tx),null);

    private void configure() {
        var policy = new WebMaintenance.Policy(false,"",0,365,1095);
        when(settings.read(eq(WebMaintenance.KEY),eq(WebMaintenance.Policy.class),any()))
                .thenReturn(new WebSettingsStore.Versioned<>("1",policy));
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"),eq(Boolean.class),any(Object[].class))).thenReturn(true);
        when(tx.getTransaction(any())).thenReturn(status);
    }

    @Test void noDeletionAfterBackupFailure() {
        configure();
        when(backups.createSystemBackup(anyString())).thenThrow(new IllegalStateException());
        maintenance.runJobs();
        verify(backups).createSystemBackup(anyString());
        verifyNoInteractions(tx);
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void failedCleanupAuditRollsBackDeletion() {
        configure();
        when(jdbc.update(startsWith("DELETE FROM"),any(Object[].class))).thenReturn(3);
        maintenance.runJobs();
        var order = inOrder(backups,tx,jdbc);
        order.verify(backups).createSystemBackup(anyString());
        order.verify(tx).getTransaction(any());
        order.verify(jdbc).update(startsWith("DELETE FROM"),any(Object[].class));
        order.verify(jdbc).update(contains("PRUNE_LOGS"),anyString());
        order.verify(tx).rollback(status);
        verify(tx,never()).commit(any());
    }

    @Test void successfulCleanupRunsOnlyOnceWithinADay() {
        configure();
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        maintenance.runJobs();
        maintenance.runJobs();
        verify(backups,times(1)).createSystemBackup(anyString());
        verify(tx,times(1)).commit(status);
    }
}
