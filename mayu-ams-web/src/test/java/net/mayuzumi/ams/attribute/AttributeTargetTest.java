package net.mayuzumi.ams.attribute;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** AttributeTarget の値が、DB の確認制約 chk_attribute_definitions_target（ams-migrate/schema-mysql84.sql）の値と同じこと */
class AttributeTargetTest {

    @Test
    void sameAsDbCheck() throws Exception {
        String ddl = Files.readString(Path.of("../ams-migrate/schema-mysql84.sql"));
        var check = Pattern.compile("CONSTRAINT `?chk_attribute_definitions_target`? CHECK \\(`?target_type`? IN \\(([^)]*)\\)\\)")
                .matcher(ddl);
        assertThat(check.find()).isTrue();
        Set<String> db = new HashSet<>();
        var value = Pattern.compile("'([^']*)'").matcher(check.group(1));
        while (value.find()) {
            db.add(value.group(1));
        }
        Set<String> code = new HashSet<>();
        Arrays.stream(AttributeTarget.values()).forEach(t -> code.add(t.code()));
        assertThat(code).isEqualTo(db);
    }

    @Test
    void fromCode() {
        assertThat(AttributeTarget.fromCode("STUDENT")).contains(AttributeTarget.STUDENT);
        assertThat(AttributeTarget.fromCode("LECTURE")).contains(AttributeTarget.LECTURE);
        assertThat(AttributeTarget.fromCode("X")).isEmpty();
        assertThat(AttributeTarget.fromCode(null)).isEmpty();
    }
}
