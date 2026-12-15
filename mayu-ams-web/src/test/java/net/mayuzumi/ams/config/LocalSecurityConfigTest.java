package net.mayuzumi.ams.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** 開発用の設定（local）は、Cloud Run（K_SERVICE がある）では起動しない */
class LocalSecurityConfigTest {

    @Test
    void cloudRunIsRejected() {
        assertThatThrownBy(() -> LocalSecurityConfig.requireNotCloudRun(Map.of("K_SERVICE", "attendance-web")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cloudShellIsAllowed() {
        assertThatCode(() -> LocalSecurityConfig.requireNotCloudRun(Map.of("HOME", "/home/user")))
                .doesNotThrowAnyException();
    }
}
