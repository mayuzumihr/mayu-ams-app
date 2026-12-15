package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * 講義コード・学籍番号・ユーザー ID に使えない値（ReservedCodes）が、詳細の画面の URL とぶつかる
 * 一覧の下の画面の URL（/lectures/new など）の、最初の段の名前と同じであること。画面を足したら、ここで気づく
 */
class ReservedCodesTest {

    // 詳細の画面が /{コード} の一覧（講義・学生・ユーザー）
    private static final String[] CONTROLLERS = {
            "net.mayuzumi.ams.lecture.LectureController",
            "net.mayuzumi.ams.student.StudentController",
            "net.mayuzumi.ams.user.UserController" };

    @Test
    void reservedCodesMatchFixedPaths() throws Exception {
        Set<String> firstSegments = new TreeSet<>();
        for (String name : CONTROLLERS) {
            for (Method method : Class.forName(name).getDeclaredMethods()) {
                paths(method).forEach(path -> {
                    String first = path.replaceFirst("^/", "").split("/")[0];
                    // /{コード} の画面と、一覧そのもの（""）は除く
                    if (!first.isEmpty() && !first.startsWith("{")) {
                        firstSegments.add(first.toLowerCase(Locale.ROOT));
                    }
                });
            }
        }
        assertThat(firstSegments).containsExactlyInAnyOrderElementsOf(ReservedCodes.VALUES);
    }

    @Test
    void ignoresCase() {
        assertThat(ReservedCodes.contains("new")).isTrue();
        assertThat(ReservedCodes.contains("NEW")).isTrue();
        assertThat(ReservedCodes.contains("Upload")).isTrue();
        assertThat(ReservedCodes.contains("news")).isFalse();
        assertThat(ReservedCodes.contains(null)).isFalse();
    }

    private static Stream<String> paths(Method method) {
        GetMapping get = method.getAnnotation(GetMapping.class);
        PostMapping post = method.getAnnotation(PostMapping.class);
        return Stream.concat(
                get == null ? Stream.empty() : Stream.concat(Arrays.stream(get.value()), Arrays.stream(get.path())),
                post == null ? Stream.empty() : Stream.concat(Arrays.stream(post.value()), Arrays.stream(post.path())));
    }
}
