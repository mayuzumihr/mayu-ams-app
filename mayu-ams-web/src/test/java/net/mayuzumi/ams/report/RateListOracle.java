package net.mayuzumi.ams.report;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 出席率リスト（①〜④）の「正しい答え」を、アプリの SQL を使わずに数える（テスト用）。
 *
 * <p>DB の表を 1 つずつそのまま読み（JOIN・集計の SQL は使わない）、Java で数える。
 * アプリの CSV（{@code /lists/{種類}/csv}）と同じ見出し・同じ列の並びの行を返すので、CSV と 1 文字ずつ比べられる。
 *
 * <p>数え方（システム仕様書 8.7・11 章）：
 * <ul>
 * <li>履修 1 件ごとに、その講義の期間内の開講時限の数（時限の数）と、期間内の出席の行を出席区分ごとに数える。
 *     出席の行がない時限は、未入力（000）に足す。</li>
 * <li>授業時限数（出席すべき時限の数）は {@code counts_as_required}、出席として数える時限数は {@code counts_as_attended} の区分の数の合計。
 *     % は授業時限数で割って小数点以下を切り捨て、授業時限数が 0 なら空。</li>
 * <li>① は学生の、③ は講義の、すべての履修を足す（率の平均にしない）。担当の講義だけを見られる人の ① は、担当の講義の履修だけを足す。</li>
 * <li>期間を指定したときは、期間内に開講時限がある講義の行だけを出す（① は、そういう講義を〈担当の講義だけを見られる人は担当の講義で〉履修している学生）。</li>
 * </ul>
 */
final class RateListOracle {

    private static final String TENANT = "NEEC";
    private static final String UNRECORDED = "000";

    /** 条件（キーワードは英数字だけを使う前提。属性は属性番号 → 選択肢コード）。 */
    record Condition(String keyword, Map<Integer, String> attrs, LocalDate from, LocalDate to) {

        static Condition none() {
            return new Condition(null, Map.of(), null, null);
        }

        boolean hasPeriod() {
            return from != null || to != null;
        }

        boolean inPeriod(LocalDate date) {
            return (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to));
        }

        /** CSV の URL のクエリー文字列。 */
        String query() {
            List<String> params = new ArrayList<>();
            if (keyword != null) {
                params.add("q=" + keyword);
            }
            attrs.forEach((no, value) -> params.add("attr_%02d=%s".formatted(no, value)));
            if (from != null) {
                params.add("from=" + from);
            }
            if (to != null) {
                params.add("to=" + to);
            }
            return String.join("&", params);
        }
    }

    private record Status(String code, String name, boolean attended, boolean required) {
    }

    private record Definition(int attrNo, String name) {
    }

    private record Student(String code, String fullName) {
    }

    private record Lecture(String code, String name) {
    }

    private record AttrRow(String code, int year, Map<Integer, String> attrs) {
    }

    private record Enrollment(String student, String lecture) {
    }

    private record Period(String lecture, LocalDate date) {
    }

    private record Attendance(String lecture, LocalDate date, String student, String status) {
    }

    private final List<Status> statuses;
    private final Map<String, List<Definition>> definitions;
    private final Map<String, String> valueNames;
    private final List<Student> students;
    private final List<Lecture> lectures;
    private final Map<String, List<AttrRow>> studentAttrs;
    private final Map<String, AttrRow> lectureAttrs;
    private final List<Enrollment> enrollments;
    private final Map<String, List<Period>> periods;
    private final Map<Enrollment, List<Attendance>> attendances;
    private final Map<String, Set<String>> instructors;
    private final Map<String, Integer> userLevels;

    /** NEEC のデータを、表を 1 つずつ読んで持つ。 */
    RateListOracle(JdbcClient jdbc) {
        statuses = jdbc.sql("SELECT status_code, status_name, counts_as_attended, counts_as_required"
                + " FROM t_attendance_statuses WHERE tenant_code = ? ORDER BY display_order, status_code")
                .param(TENANT)
                .query((rs, n) -> new Status(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4)))
                .list();
        definitions = new HashMap<>();
        jdbc.sql("SELECT target_type, attr_no, attr_name FROM t_attribute_definitions WHERE tenant_code = ?"
                + " ORDER BY display_order, attr_no")
                .param(TENANT)
                .query((rs, n) -> Map.entry(rs.getString(1), new Definition(rs.getInt(2), rs.getString(3))))
                .list()
                .forEach(e -> definitions.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        valueNames = new HashMap<>();
        jdbc.sql("SELECT value_code, value_name FROM t_attribute_values WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list()
                .forEach(e -> valueNames.put(e.getKey(), e.getValue()));
        students = jdbc.sql("SELECT student_code, family_name, given_name FROM t_students"
                + " WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> new Student(rs.getString(1), Stream.of(rs.getString(2), rs.getString(3))
                        .filter(Objects::nonNull).collect(Collectors.joining(" "))))
                .list();
        lectures = jdbc.sql("SELECT lecture_code, lecture_name FROM t_lectures WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> new Lecture(rs.getString(1), rs.getString(2)))
                .list();
        studentAttrs = new HashMap<>();
        attrRows(jdbc, "t_student_attributes", "student_code")
                .forEach(row -> studentAttrs.computeIfAbsent(row.code(), k -> new ArrayList<>()).add(row));
        lectureAttrs = new HashMap<>();
        attrRows(jdbc, "t_lecture_attributes", "lecture_code").forEach(row -> lectureAttrs.put(row.code(), row));
        enrollments = jdbc.sql("SELECT student_code, lecture_code FROM t_enrollments WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> new Enrollment(rs.getString(1), rs.getString(2)))
                .list();
        periods = new HashMap<>();
        jdbc.sql("SELECT lecture_code, lecture_date FROM t_lecture_periods WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> new Period(rs.getString(1), rs.getDate(2).toLocalDate()))
                .list()
                .forEach(p -> periods.computeIfAbsent(p.lecture(), k -> new ArrayList<>()).add(p));
        attendances = new HashMap<>();
        jdbc.sql("SELECT lecture_code, lecture_date, student_code, status_code FROM t_attendances WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> new Attendance(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getString(3),
                        rs.getString(4)))
                .list()
                .forEach(a -> attendances.computeIfAbsent(new Enrollment(a.student(), a.lecture()),
                        k -> new ArrayList<>()).add(a));
        instructors = new HashMap<>();
        jdbc.sql("SELECT user_id, lecture_code FROM t_lecture_instructors WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list()
                .forEach(e -> instructors.computeIfAbsent(e.getKey(), k -> new HashSet<>()).add(e.getValue()));
        userLevels = new HashMap<>();
        jdbc.sql("SELECT user_id, role_code FROM t_users WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list()
                .forEach(e -> userLevels.put(e.getKey(), jdbc.sql(
                        "SELECT permission_level FROM t_user_roles WHERE tenant_code = ? AND role_code = ?")
                        .param(TENANT).param(e.getValue()).query(Integer.class).single()));
    }

    private static List<AttrRow> attrRows(JdbcClient jdbc, String table, String keyColumn) {
        String columns = Stream.iterate(1, i -> i + 1).limit(10).map(i -> "attr_%02d".formatted(i))
                .collect(Collectors.joining(", "));
        return jdbc.sql("SELECT " + keyColumn + ", fiscal_year, " + columns + " FROM " + table + " WHERE tenant_code = ?")
                .param(TENANT)
                .query((rs, n) -> {
                    Map<Integer, String> attrs = new HashMap<>();
                    for (int i = 1; i <= 10; i++) {
                        attrs.put(i, rs.getString(2 + i));
                    }
                    return new AttrRow(rs.getString(1), rs.getInt(2), attrs);
                })
                .list();
    }

    /**
     * そのユーザーが見たときのリストの CSV（見出しの行と、並び順の行）。
     *
     * @param list   リストの種類
     * @param userId ログインする人（権限レベル 5・6 なら担当の講義だけ、1〜4 ならすべて）
     * @param c      条件
     * @return 見出しを先頭にした行
     */
    List<List<String>> csv(RateList list, String userId, Condition c) {
        Set<String> viewer = userLevels.get(userId) >= 5 ? instructors.getOrDefault(userId, Set.of()) : null;
        List<List<String>> rows = new ArrayList<>();
        rows.add(headings(list));
        switch (list) {
            case STUDENTS_SUMMARY -> students.stream().sorted(Comparator.comparing(Student::code)).forEach(s -> {
                AttrRow attrs = studentRow(s, c);
                List<Enrollment> mine = enrollments.stream()
                        .filter(e -> e.student().equals(s.code()) && (viewer == null || viewer.contains(e.lecture())))
                        .toList();
                if (attrs == null || (viewer != null && mine.isEmpty())
                        || (c.hasPeriod() && mine.stream().noneMatch(e -> opened(e.lecture(), c)))) {
                    return;
                }
                rows.add(row(list, s, null, attrs, 0, mine, c));
            });
            case STUDENT_LECTURES -> enrollments.stream()
                    .sorted(Comparator.comparing(Enrollment::student).thenComparing(Enrollment::lecture))
                    .forEach(e -> {
                        Student s = student(e.student());
                        AttrRow attrs = studentRow(s, c);
                        if (attrs == null || (viewer != null && !viewer.contains(e.lecture()))
                                || (c.hasPeriod() && !opened(e.lecture(), c))) {
                            return;
                        }
                        rows.add(row(list, s, lecture(e.lecture()), attrs, 0, List.of(e), c));
                    });
            case LECTURES_SUMMARY -> lectures.stream().sorted(Comparator.comparing(Lecture::code)).forEach(l -> {
                AttrRow attrs = lectureRow(l, c);
                if (attrs == null || (viewer != null && !viewer.contains(l.code()))
                        || (c.hasPeriod() && !opened(l.code(), c))) {
                    return;
                }
                List<Enrollment> mine = enrollments.stream().filter(e -> e.lecture().equals(l.code())).toList();
                rows.add(row(list, null, l, attrs, mine.size(), mine, c));
            });
            case LECTURE_STUDENTS -> enrollments.stream()
                    .sorted(Comparator.comparing(Enrollment::lecture).thenComparing(Enrollment::student))
                    .forEach(e -> {
                        Lecture l = lecture(e.lecture());
                        AttrRow attrs = lectureRow(l, c);
                        if (attrs == null || (viewer != null && !viewer.contains(l.code()))
                                || (c.hasPeriod() && !opened(l.code(), c))) {
                            return;
                        }
                        rows.add(row(list, student(e.student()), l, attrs, 0, List.of(e), c));
                    });
        }
        return rows;
    }

    // ①②：キーワードと学生の属性。属性の条件に合う年度のうち、いちばん新しい年度の行（条件がなく行もなければ空の行）。合わなければ null
    private AttrRow studentRow(Student s, Condition c) {
        if (c.keyword() != null && !contains(s.code(), c.keyword()) && !contains(s.fullName().replace(" ", ""), c.keyword())
                && !contains(s.fullName(), c.keyword())) {
            return null;
        }
        AttrRow best = studentAttrs.getOrDefault(s.code(), List.of()).stream()
                .filter(row -> matches(row, c.attrs()))
                .max(Comparator.comparingInt(AttrRow::year))
                .orElse(null);
        if (best == null && !c.attrs().isEmpty()) {
            return null;
        }
        return best == null ? new AttrRow(s.code(), 0, Map.of()) : best;
    }

    // ③④：キーワードと講義の属性（講義に 1 行）。合わなければ null
    private AttrRow lectureRow(Lecture l, Condition c) {
        if (c.keyword() != null && !contains(l.code(), c.keyword()) && !contains(l.name(), c.keyword())) {
            return null;
        }
        AttrRow row = lectureAttrs.get(l.code());
        if (!c.attrs().isEmpty() && (row == null || !matches(row, c.attrs()))) {
            return null;
        }
        return row == null ? new AttrRow(l.code(), 0, Map.of()) : row;
    }

    private static boolean matches(AttrRow row, Map<Integer, String> attrs) {
        return attrs.entrySet().stream().allMatch(a -> a.getValue().equalsIgnoreCase(row.attrs().get(a.getKey())));
    }

    private static boolean contains(String text, String keyword) {
        return text != null && text.toUpperCase().contains(keyword.toUpperCase());
    }

    private boolean opened(String lecture, Condition c) {
        return periods.getOrDefault(lecture, List.of()).stream().anyMatch(p -> c.inPeriod(p.date()));
    }

    private Student student(String code) {
        return students.stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow();
    }

    private Lecture lecture(String code) {
        return lectures.stream().filter(l -> l.code().equals(code)).findFirst().orElseThrow();
    }

    private List<String> headings(RateList list) {
        List<String> h = new ArrayList<>();
        List<String> student = List.of("学籍番号", "氏名");
        List<String> lecture = List.of("講義コード", "講義名");
        h.addAll(list.studentFirst() ? student : lecture);
        definitions.getOrDefault(list.studentFirst() ? "STUDENT" : "LECTURE", List.of()).forEach(d -> h.add(d.name()));
        if (list == RateList.LECTURES_SUMMARY) {
            h.add("履修者数");
        }
        if (list == RateList.STUDENT_LECTURES || list == RateList.LECTURE_STUDENTS) {
            h.addAll(list.studentFirst() ? lecture : student);
        }
        h.add("授業時限数");
        statuses.forEach(st -> h.add(st.name()));
        statuses.stream().filter(Status::required).forEach(st -> h.add(st.name() + " (%)"));
        h.add("時限出席率 (%)");
        return h;
    }

    private List<String> row(RateList list, Student s, Lecture l, AttrRow attrs, int enrolled, List<Enrollment> counted,
            Condition c) {
        // 出席区分ごとの時限の数
        Map<String, Integer> counts = new LinkedHashMap<>();
        statuses.forEach(st -> counts.put(st.code(), 0));
        for (Enrollment e : counted) {
            long slots = periods.getOrDefault(e.lecture(), List.of()).stream().filter(p -> c.inPeriod(p.date())).count();
            List<Attendance> rows = attendances.getOrDefault(e, List.of()).stream()
                    .filter(a -> c.inPeriod(a.date())).toList();
            rows.forEach(a -> counts.merge(a.status(), 1, Integer::sum));
            counts.merge(UNRECORDED, (int) (slots - rows.size()), Integer::sum);
        }
        int required = statuses.stream().filter(Status::required).mapToInt(st -> counts.get(st.code())).sum();
        int attended = statuses.stream().filter(Status::attended).mapToInt(st -> counts.get(st.code())).sum();

        List<String> values = new ArrayList<>();
        List<String> student = s == null ? List.of() : List.of(s.code(), s.fullName());
        List<String> lecture = l == null ? List.of() : List.of(l.code(), l.name());
        values.addAll(list.studentFirst() ? student : lecture);
        definitions.getOrDefault(list.studentFirst() ? "STUDENT" : "LECTURE", List.of())
                .forEach(d -> values.add(name(attrs.attrs().get(d.attrNo()))));
        if (list == RateList.LECTURES_SUMMARY) {
            values.add(String.valueOf(enrolled));
        }
        if (list == RateList.STUDENT_LECTURES || list == RateList.LECTURE_STUDENTS) {
            values.addAll(list.studentFirst() ? lecture : student);
        }
        values.add(String.valueOf(required));
        statuses.forEach(st -> values.add(String.valueOf(counts.get(st.code()))));
        statuses.stream().filter(Status::required).forEach(st -> values.add(percent(counts.get(st.code()), required)));
        values.add(percent(attended, required));
        return values;
    }

    private String name(String code) {
        return code == null ? "" : valueNames.getOrDefault(code, code);
    }

    private static String percent(int count, int required) {
        return required == 0 ? "" : String.valueOf(count * 100 / required);
    }
}
