import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * neec-eiso-ams の MariaDB ダンプ（.sql.gz）から、匿名化したデータだけの SQL（.sql.gz）を作る。
 * 元に戻す方法はない（対応表は保存しない）。
 *
 * 使い方: java ams-migrate/tools/AnonymizeDump.java <入力.sql.gz> <出力.sql.gz>
 *
 * - 出力は INSERT 文だけ。テーブルは ams-migrate/schema-mysql84.sql で先に作っておくこと
 * - 外部キーを有効にしたまま読み込めるよう、テーブルを依存順に並べ替えて出力する
 * - SPRING_SESSION / SPRING_SESSION_ATTRIBUTES は出力しない
 * - 匿名化する列:
 *     t_students        : family_name, given_name, family_name_kana, given_name_kana → ダミー、note → NULL
 *     t_users           : user_id → user00001 形式（全テーブルで同じ対応）、氏名・フリガナ・略称・メール → ダミー
 *     t_lecture_instructors, t_user_identities : user_id → 同上
 *     t_user_identities : match_value, idp_subject → ダミー
 * - 前提: 1 行に 1 レコード（"(...)," / "(...);"）の mysqldump 形式。列の並びは schema-mysql84.sql と同じ
 * - 実データを標準出力に出さない（件数だけを出す）
 */
public class AnonymizeDump {

    /** 出力するテーブルと順序（外部キーの参照先が先） */
    static final List<String> ORDER = List.of(
            "t_tenants", "t_tenant_idp_types", "t_tenant_idps",
            "t_user_roles", "t_users", "t_user_identities",
            "t_attribute_definitions", "t_attribute_values", "t_attribute_nodes",
            "t_students", "t_student_attributes",
            "t_lectures", "t_lecture_attributes", "t_lecture_instructors", "t_lecture_periods",
            "t_enrollments", "t_attendance_statuses", "t_attendances");

    static final Set<String> SKIP = Set.of("SPRING_SESSION", "SPRING_SESSION_ATTRIBUTES");

    /** 匿名化するテーブルの列数（構造が想定と違えば止める） */
    static final Map<String, Integer> COLUMNS = Map.of(
            "t_students", 7, "t_users", 10, "t_lecture_instructors", 3, "t_user_identities", 7);

    static final Map<String, String> userIdMap = new HashMap<>();
    static int studentSeq = 0;

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: java AnonymizeDump.java <in.sql.gz> <out.sql.gz>");
            System.exit(1);
        }
        Path in = Path.of(args[0]), out = Path.of(args[1]);
        Path tmp = Files.createTempDirectory(out.toAbsolutePath().getParent(), ".anonymize-");
        Map<String, Writer> writers = new HashMap<>();
        Map<String, Long> rows = new TreeMap<>();
        long skipped = 0;
        try {
            // 1 回目: テーブルごとの一時ファイルに振り分けながら匿名化
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(Files.newInputStream(in), 1 << 16), StandardCharsets.UTF_8), 1 << 20)) {
                String line, table = null;
                boolean inInsert = false, skipping = false;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("INSERT INTO `")) {
                        table = line.substring(13, line.indexOf('`', 13));
                        if (!line.equals("INSERT INTO `" + table + "` VALUES"))
                            throw new IllegalStateException("想定外の INSERT 形式: " + table);
                        skipping = SKIP.contains(table);
                        if (!skipping && !ORDER.contains(table))
                            throw new IllegalStateException("想定外のテーブル: " + table);
                        inInsert = true;
                        if (!skipping) {
                            String t = table;
                            Writer w = writers.computeIfAbsent(t, k -> open(tmp.resolve(k + ".sql")));
                            w.write(line);
                            w.write('\n');
                        }
                        continue;
                    }
                    if (!inInsert) continue;                       // DDL やコメントは捨てる
                    if (!line.startsWith("("))
                        throw new IllegalStateException("INSERT の途中に想定外の行（" + table + "）");
                    char end = line.charAt(line.length() - 1);
                    if (end != ',' && end != ';')
                        throw new IllegalStateException("行末が想定外（" + table + "）");
                    if (end == ';') inInsert = false;
                    if (skipping) { skipped++; continue; }

                    String body = line.substring(0, line.length() - 1);   // "(...)"
                    String outRow = COLUMNS.containsKey(table) ? anonymize(table, body) : body;
                    Writer w = writers.get(table);
                    w.write(outRow);
                    w.write(end);
                    w.write('\n');
                    rows.merge(table, 1L, Long::sum);
                }
            }
            for (Writer w : writers.values()) w.close();

            // 2 回目: 依存順につなげて 1 つの .sql.gz にする
            try (Writer w = new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(out), 1 << 16), StandardCharsets.UTF_8), 1 << 20)) {
                w.write("-- mayu-ams-app 用の匿名化済みデータ（元: " + in.getFileName() + "）\n");
                w.write("-- 生成: ams-migrate/tools/AnonymizeDump.java。テーブルは schema-mysql84.sql で作成済みであること\n");
                for (String t : ORDER) w.write("--   " + t + ": " + rows.getOrDefault(t, 0L) + " rows\n");
                w.write("SET NAMES utf8mb4;\n");
                for (String t : ORDER) {
                    Path p = tmp.resolve(t + ".sql");
                    if (!Files.exists(p)) continue;
                    w.write("\n-- " + t + "\n");
                    try (Reader tr = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                        tr.transferTo(w);
                    }
                }
            }
        } finally {
            for (Writer w : writers.values()) try { w.close(); } catch (IOException ignored) { }
            try (var s = Files.list(tmp)) { for (Path p : s.toList()) Files.delete(p); }
            Files.delete(tmp);
        }

        System.out.println("出力: " + out);
        for (String t : ORDER) System.out.printf("  %-26s %,12d rows%n", t, rows.getOrDefault(t, 0L));
        System.out.printf("  %-26s %,12d rows%n", "(SPRING_SESSION* 除外)", skipped);
        System.out.printf("匿名化: 学生 %,d 人、ユーザー ID %,d 件%n", studentSeq, userIdMap.size());
    }

    static Writer open(Path p) {
        try {
            return Files.newBufferedWriter(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------

    static String anonymize(String table, String body) {
        List<String> v = parse(body);
        if (v.size() != COLUMNS.get(table))
            throw new IllegalStateException(table + " の列数が想定外: " + v.size());
        switch (table) {
            case "t_students" -> {
                // tenant_code, student_code, family_name, given_name, family_name_kana, given_name_kana, note
                String no = String.format("%06d", ++studentSeq);
                v.set(2, q("学生"));
                v.set(3, q(no));
                if (!isNull(v.get(4))) v.set(4, q("ガクセイ"));
                if (!isNull(v.get(5))) v.set(5, q(no));
                v.set(6, "NULL");
            }
            case "t_users" -> {
                // tenant_code, user_id, role_code, family_name, given_name, family_name_kana, given_name_kana,
                // short_name, email, last_accessed_at
                String id = userId(v.get(1));
                String no = id.substring("user".length());
                v.set(1, q(id));
                v.set(3, q("職員"));
                v.set(4, q(no));
                if (!isNull(v.get(5))) v.set(5, q("ショクイン"));
                if (!isNull(v.get(6))) v.set(6, q(no));
                if (!isNull(v.get(7))) v.set(7, q("職員" + no));
                if (!isNull(v.get(8))) v.set(8, q(id + "@example.invalid"));
            }
            case "t_lecture_instructors" -> {
                // tenant_code, lecture_code, user_id
                v.set(2, q(userId(v.get(2))));
            }
            case "t_user_identities" -> {
                // tenant_code, user_id, idp_code, match_value, idp_subject, linked_at, last_login_at
                String id = userId(v.get(1));
                v.set(1, q(id));
                if (!isNull(v.get(3))) v.set(3, q(id + "@example.invalid"));
                if (!isNull(v.get(4))) v.set(4, q("subject-" + id));
            }
            default -> throw new IllegalStateException(table);
        }
        return "(" + String.join(",", v) + ")";
    }

    /** 元の user_id（SQL のリテラルのまま）→ user00001 形式。同じ値には同じ ID を返す */
    static String userId(String rawLiteral) {
        if (isNull(rawLiteral)) throw new IllegalStateException("user_id が NULL");
        return userIdMap.computeIfAbsent(rawLiteral, k -> String.format("user%05d", userIdMap.size() + 1));
    }

    static boolean isNull(String token) {
        return token.equals("NULL");
    }

    static String q(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** "(a,'b\'c',NULL)" を値のリテラルのリストに分ける */
    static List<String> parse(String body) {
        if (body.charAt(0) != '(' || body.charAt(body.length() - 1) != ')')
            throw new IllegalStateException("行の形式が想定外");
        List<String> out = new ArrayList<>();
        int i = 1, n = body.length() - 1;
        while (i < n) {
            int start = i;
            if (body.charAt(i) == '\'') {
                i++;
                while (true) {
                    if (i >= n) throw new IllegalStateException("文字列が閉じていない");
                    char c = body.charAt(i);
                    if (c == '\\') { i += 2; continue; }
                    if (c == '\'') {
                        if (i + 1 < n && body.charAt(i + 1) == '\'') { i += 2; continue; }
                        i++;
                        break;
                    }
                    i++;
                }
            } else {
                while (i < n && body.charAt(i) != ',') i++;
            }
            out.add(body.substring(start, i));
            if (i < n) {
                if (body.charAt(i) != ',') throw new IllegalStateException("区切りが想定外");
                i++;
            }
        }
        return out;
    }
}
