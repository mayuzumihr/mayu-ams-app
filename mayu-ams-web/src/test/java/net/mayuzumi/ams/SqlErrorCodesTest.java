package net.mayuzumi.ams;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;

/** sql-error-codes.xml：MySQL のエラー番号が、アプリの受け止める Spring の例外になる */
class SqlErrorCodesTest {

    private final SQLErrorCodeSQLExceptionTranslator translator = new SQLErrorCodeSQLExceptionTranslator("MySQL");

    private Exception translate(String state, int code) {
        return translator.translate("テスト", "SQL", new SQLException("エラー", state, code));
    }

    @Test
    void checkConstraintViolationIsDataIntegrityViolation() {
        // 3819 確認制約に反した（SQLSTATE HY000）
        assertThat(translate("HY000", 3819)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void conflictsStayRetryable() {
        // ConflictRetry がやり直すもの
        assertThat(translate("23000", 1062)).isInstanceOf(DuplicateKeyException.class);
        assertThat(translate("40001", 1213)).isInstanceOf(PessimisticLockingFailureException.class);
        assertThat(translate("HY000", 1205)).isInstanceOf(CannotAcquireLockException.class);
    }

    @Test
    void codesNotListedFallBackToTheExceptionType() {
        // 1048 NOT NULL の列に NULL（表にないので、SQLSTATE 23000 から決まる）
        assertThat(translate("23000", 1048)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
