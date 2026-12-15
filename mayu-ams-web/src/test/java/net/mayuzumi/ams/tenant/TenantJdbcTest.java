package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class TenantJdbcTest {

    private final JdbcClient jdbc = mock(JdbcClient.class);
    private final JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
    private final TenantJdbc tenantJdbc = new TenantJdbc(jdbc);
    private final TenantContext neec = new TenantContext("NEEC");

    @Test
    void tenantParamIsBound() {
        when(jdbc.sql(anyString())).thenReturn(spec);
        when(spec.param("tenant", "NEEC")).thenReturn(spec);

        tenantJdbc.sql(neec, "SELECT lecture_code FROM t_lectures WHERE tenant_code = :tenant");

        verify(spec).param("tenant", "NEEC");
    }

    @Test
    void sqlWithoutTenantParamIsRejected() {
        assertThatThrownBy(() -> tenantJdbc.sql(neec, "SELECT lecture_code FROM t_lectures"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void similarParamNameIsRejected() {
        assertThatThrownBy(() -> tenantJdbc.sql(neec, "SELECT lecture_code FROM t_lectures WHERE tenant_code IN (:tenants)"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullTenantIsRejected() {
        assertThatThrownBy(() -> tenantJdbc.sql(null, "SELECT 1 FROM t_tenants WHERE tenant_code = :tenant"))
                .isInstanceOf(NullPointerException.class);
    }
}
