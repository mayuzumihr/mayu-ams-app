package net.mayuzumi.ams.lecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.UncategorizedSQLException;

/** 同時に書き込まれたためのエラーだけをやり直す */
class ConflictRetryTest {

    @Test
    void onlyConflictErrorsAreRetried() {
        // やり直すもの：主キーの重複、デッドロック、読んだあとに行が変わった（1020）、ロック待ちの時間切れ（1205）
        assertThat(ConflictRetry.isConflict(new DuplicateKeyException("重複"))).isTrue();
        assertThat(ConflictRetry.isConflict(new DeadlockLoserDataAccessException("デッドロック", null))).isTrue();
        assertThat(ConflictRetry.isConflict(
                new UncategorizedSQLException("追加", "INSERT", new SQLException("変わった", "HY000", 1020)))).isTrue();
        assertThat(ConflictRetry.isConflict(
                new UncategorizedSQLException("追加", "INSERT", new SQLException("時間切れ", "HY000", 1205)))).isTrue();
        // やり直さないもの：外部キーなど、やり直しても通らないエラー
        assertThat(ConflictRetry.isConflict(new DataIntegrityViolationException("外部キー"))).isFalse();
        assertThat(ConflictRetry.isConflict(
                new UncategorizedSQLException("追加", "INSERT", new SQLException("ほか", "42000", 1064)))).isFalse();
    }
}
