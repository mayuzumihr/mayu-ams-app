package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** PermissionLevel の値が、DB の確認制約 chk_user_roles_level（ams-migrate/schema-mysql84.sql）の範囲と同じこと */
class PermissionLevelTest {

    @Test
    void sameAsDbCheck() throws Exception {
        String ddl = Files.readString(Path.of("../ams-migrate/schema-mysql84.sql"));
        var check = Pattern.compile("CONSTRAINT `?chk_user_roles_level`? CHECK \\(`?permission_level`? BETWEEN (\\d+) AND (\\d+)\\)")
                .matcher(ddl);
        assertThat(check.find()).isTrue();
        int[] values = Arrays.stream(PermissionLevel.values()).mapToInt(PermissionLevel::value).toArray();
        // 1 から順に、すきまなく並ぶ（上のレベルは下のレベルのできることをすべて持つ形）
        for (int i = 0; i < values.length; i++) {
            assertThat(values[i]).isEqualTo(i + 1);
        }
        assertThat(values[0]).isEqualTo(Integer.parseInt(check.group(1)));
        assertThat(values[values.length - 1]).isEqualTo(Integer.parseInt(check.group(2)));
    }

    @Test
    void ofFindsOnlyKnownValues() {
        assertThat(PermissionLevel.of(1)).contains(PermissionLevel.ALL_MENUS);
        assertThat(PermissionLevel.of(6)).contains(PermissionLevel.VIEW_OWN_LECTURES);
        assertThat(PermissionLevel.of(0)).isEmpty();
        assertThat(PermissionLevel.of(7)).isEmpty();
    }

    @Test
    void defaultIsFive() {
        assertThat(PermissionLevel.DEFAULT.value()).isEqualTo(5);
    }
}
