package net.mayuzumi.ams.student;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

import net.mayuzumi.ams.attribute.AttributeCatalog;
import net.mayuzumi.ams.attribute.AttributeCsv;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.tenant.CodeRule;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CodeStart;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;
import net.mayuzumi.ams.web.DataCsv;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.ReservedCodes;

/**
 * 学生の CSV ファイルのアップロード（列・テンプレートファイル・チェック）。流れは {@link CsvUpload}。
 *
 * <p>列は 学籍番号・姓・名・姓のフリガナ・名のフリガナ・備考・年度と、その年度の学生の属性（{@code t_attribute_definitions} の STUDENT。{@link AttributeCsv}）。
 * 登録の画面と同じく、学生と最初の年度の属性の行を作る。2 年目からの年度の属性は、学生の詳細の画面で足す。
 * 年度と属性はどちらも入力し、片方からもう片方を作らない。
 *
 * 備考は改行を使える（欄を " で囲んで書く）。
 *
 * <p>すでにある学籍番号、ファイルの中の重複（大文字・小文字だけの違いも）はエラーにする（上書きしない）。
 */
@Component
class StudentCsv implements DataCsv<StudentCsv.Entry> {

    // 年度の列は 7 列目、学生の属性の列は 8 列目から
    private static final int YEAR_COLUMN = 6;
    private static final int FIRST_ATTRIBUTE = 7;
    private static final int SAMPLES = 3;
    private static final List<String> SAMPLE_GIVEN_NAMES = List.of("太郎", "花子", "次郎");
    private static final List<String> SAMPLE_GIVEN_NAMES_KANA = List.of("タロウ", "ハナコ", "ジロウ");

    /**
     * 登録する 1 件（チェックしたあとの値）。
     *
     * @param student 学生
     * @param year    最初の年度
     * @param values  その年度の属性（属性番号 → 選択肢コード。登録されている形に直したもの）
     */
    record Entry(StudentRow student, int year, Map<Integer, String> values) {
    }

    private final StudentRepository students;
    private final AttributeRepository attributes;
    private final CodeRuleDirectory codeRules;
    private final TenantCalendar calendar;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param students   学生のリポジトリ
     * @param attributes 属性を読むリポジトリ
     * @param codeRules  学籍番号のルールを読む部品
     * @param calendar   今の年度を読む部品（見本の行に使う）
     * @param limits     アップロードの上限
     */
    StudentCsv(StudentRepository students, AttributeRepository attributes, CodeRuleDirectory codeRules,
            TenantCalendar calendar, CsvUploadLimits limits) {
        this.students = students;
        this.attributes = attributes;
        this.codeRules = codeRules;
        this.calendar = calendar;
        this.limits = limits;
    }

    @Override
    public String subject() {
        return "学生";
    }

    @Override
    public String listPath() {
        return "/students";
    }

    @Override
    public String fileName() {
        return "students";
    }

    @Override
    public CsvUploadLimits.Limit limit() {
        return limits.students();
    }

    @Override
    public Optional<String> insertAll(TenantContext tenant, List<Entry> rows) {
        students.insertAll(tenant, rows);
        return Optional.empty();
    }

    /**
     * CSV の列を作る（属性の列は、テナントの属性の定義から作る）。
     *
     * @param tenant ログインしている人のテナント
     * @return CSV の列
     */
    @Override
    public List<CsvUpload.Column> columns(TenantContext tenant) {
        return columns(attributes.findCatalog(tenant, AttributeTarget.STUDENT), codeRules.studentCode(tenant));
    }

    private static List<CsvUpload.Column> columns(AttributeCatalog catalog, CodeRule rule) {
        String name = StudentController.NAME_MAX + " 文字まで";
        List<CsvUpload.Column> columns = new ArrayList<>(List.of(
                new CsvUpload.Column("学籍番号", true, rule.description()),
                new CsvUpload.Column("姓", true, name),
                new CsvUpload.Column("名", true, name),
                new CsvUpload.Column("姓のフリガナ", false, StudentController.KANA_MAX + " 文字まで"),
                new CsvUpload.Column("名のフリガナ", false, StudentController.KANA_MAX + " 文字まで"),
                new CsvUpload.Column("備考", false, FormText.NOTE_MAX + " 文字まで（改行を使える）"),
                new CsvUpload.Column("年度", true, StudentController.YEAR_MIN + "〜" + StudentController.YEAR_MAX
                        + " の数字（右の属性の年度。属性の年度とは別に書く）")));
        columns.addAll(AttributeCsv.columns(catalog));
        return columns;
    }

    /**
     * アップロードの画面（手順 1：ファイルの選択）を出す。属性の選択肢のコードの一覧も出す。
     *
     * @param tenant ログインしている人のテナント
     * @param errors 前の送信のエラー（はじめて開いたときは空）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @Override
    public String showForm(TenantContext tenant, List<String> errors, Model model) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        return CsvUpload.showForm(model, subject(), listPath(), columns(catalog, codeRules.studentCode(tenant)),
                List.of("2 年目からの年度の属性は、学生の詳細の画面で足してください。"), AttributeCsv.choices(catalog),
                errors, limits, limit());
    }

    /**
     * テンプレートファイルの見本の 3 行を作る。
     *
     * <p>学籍番号はテナントのルールに合わせ（{@code CodeRule.example}）、年度は今の年度（DB の CURDATE。4 月始まり）、
     * 属性は木にある組み合わせと、コードに年度の数字を含む選択肢にする（{@link AttributeCatalog#samples}）。
     *
     * @param tenant ログインしている人のテナント
     * @return 見本の行
     */
    @Override
    public List<List<String>> samples(TenantContext tenant) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        CodeRule rule = codeRules.studentCode(tenant);
        int year = calendar.currentFiscalYear(tenant);
        List<Map<Integer, String>> values = catalog.samples(SAMPLES, String.valueOf(year));
        List<List<String>> samples = new ArrayList<>();
        for (int i = 0; i < SAMPLES; i++) {
            List<String> sample = new ArrayList<>(List.of(rule.example(i + 1), "サンプル", SAMPLE_GIVEN_NAMES.get(i),
                    "サンプル", SAMPLE_GIVEN_NAMES_KANA.get(i), "", String.valueOf(year)));
            sample.addAll(AttributeCsv.sample(catalog, values.get(i)));
            samples.add(sample);
        }
        return samples;
    }

    /**
     * 学生データのダウンロードの行を作る（テンプレートファイルと同じ列）。
     *
     * <p>学籍番号・姓・名・フリガナ・備考と、一覧に出している年度（条件に合う年度のうちいちばん新しい年度）とその年度の属性の選択肢コード
     * （値のない欄・属性の行のない学生の年度は空）。学生 1 人に 1 行で、ほかの年度の属性は出さない。
     *
     * @param tenant ログインしている人のテナント
     * @param rows   学生（一覧と同じ条件で読んだもの。備考は {@link StudentRepository#findNotes} で読み足す）
     * @return CSV のデータの行
     */
    List<List<String>> records(TenantContext tenant, List<StudentListRow> rows) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        // 一覧の行には備考がないので、学籍番号（小文字）→ 備考 を別に読む
        Map<String, String> notes = students.findNotes(tenant);
        List<List<String>> records = new ArrayList<>();
        for (StudentListRow row : rows) {
            StudentRow student = row.student();
            List<String> record = new ArrayList<>(List.of(student.studentCode(), nonNull(student.familyName()),
                    nonNull(student.givenName()), nonNull(student.familyNameKana()),
                    nonNull(student.givenNameKana()),
                    nonNull(notes.get(student.studentCode().toLowerCase(Locale.ROOT))),
                    row.fiscalYear() == null ? "" : String.valueOf(row.fiscalYear())));
            catalog.definitions().forEach(d -> record.add(nonNull(row.attr(d.attrNo()))));
            records.add(record);
        }
        return records;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    /**
     * ファイルの文字を読み、すべての行をチェックする（DB は読むだけ）。
     *
     * <p>確認の画面の「次へ」と、「登録」でもう一度チェックするときに使う。
     *
     * @param tenant ログインしている人のテナント
     * @param text   ファイルの文字
     * @return チェックの結果（エラーが 1 つでもあれば、登録しない）
     */
    @Override
    public CsvUpload.Checked<Entry> check(TenantContext tenant, String text) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        CodeRule rule = codeRules.studentCode(tenant);
        List<CsvUpload.Column> columns = columns(catalog, rule);
        CsvUpload.Read read = CsvUpload.read(text, columns.stream().map(CsvUpload.Column::name).toList(),
                limits.students().maxRows());
        if (!read.errors().isEmpty()) {
            return new CsvUpload.Checked<>(List.of(), List.of(), read.errors());
        }
        Set<String> existing = students.existingCodes(tenant, read.rows().stream()
                .map(row -> CsvUpload.code(row.get(0)))
                .filter(rule::matches)
                .toList());
        Map<String, Integer> seen = new HashMap<>();
        List<Entry> entries = new ArrayList<>();
        List<List<String>> preview = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (CsvUpload.Row row : read.rows()) {
            int before = errors.size();
            String code = CsvUpload.code(row.get(0));
            String key = code.toLowerCase(Locale.ROOT);
            if (!rule.matches(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号「" + code + "」は、" + rule.description()
                        + "で書いてください。"));
            } else if (seen.containsKey(key)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号「" + code + "」は、" + seen.get(key)
                        + " 行目と同じです。"));
            } else if (CodeStart.isSymbol(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), CodeStart.message("学籍番号", code)));
            } else if (ReservedCodes.contains(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), ReservedCodes.message("学籍番号", code)));
            } else if (existing.contains(key)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号「" + code + "」は、すでに登録されています。"));
            }
            seen.putIfAbsent(key, row.lineNo());
            StudentRow student = new StudentRow(code, FormText.clean(row.get(1)), FormText.clean(row.get(2)),
                    FormText.clean(row.get(3)), FormText.clean(row.get(4)), FormText.note(row.get(5)));
            StudentController.validateFields(student)
                    .ifPresent(e -> errors.add(CsvUpload.lineError(row.lineNo(), e)));
            Integer year = StudentController.parseYear(CsvUpload.code(row.get(YEAR_COLUMN)));
            if (year == null) {
                errors.add(CsvUpload.lineError(row.lineNo(), StudentController.yearError()));
            }
            Map<Integer, String> values = AttributeCsv.read(catalog, row, FIRST_ATTRIBUTE, errors);
            if (errors.size() == before) {
                entries.add(new Entry(student, year, values));
                List<String> shown = new ArrayList<>(List.of(String.valueOf(row.lineNo()), code,
                        student.familyName(), student.givenName(), nonNull(student.familyNameKana()),
                        nonNull(student.givenNameKana()), nonNull(student.note()), String.valueOf(year)));
                shown.addAll(AttributeCsv.preview(catalog, values));
                preview.add(shown);
            }
        }
        return errors.isEmpty() ? new CsvUpload.Checked<>(entries, preview, List.of())
                : new CsvUpload.Checked<>(List.of(), List.of(), errors);
    }
}
