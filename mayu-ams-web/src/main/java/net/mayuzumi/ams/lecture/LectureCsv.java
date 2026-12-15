package net.mayuzumi.ams.lecture;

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
 * 講義の CSV ファイルのアップロード（列・テンプレートファイル・チェック）。流れは {@link CsvUpload}。
 *
 * <p>列は 講義コード・講義名・備考・年度と、講義の属性（{@code t_attribute_definitions} の LECTURE。{@link AttributeCsv}。期は属性の列で書く。
 * 「期」の列があった前のテンプレートファイルは、見出しが違うので読まない）。
 * 備考は改行を使える（欄を " で囲んで書く）。
 * チェックは登録の画面と同じ（講義コードのルール、講義名・備考・年度、属性）で、そのほかに
 * すでにある講義コードと、ファイルの中で同じ講義コード（大文字・小文字だけが違うものも）をエラーにする（上書きしない）。
 */
@Component
class LectureCsv implements DataCsv<LectureCsv.Entry> {

    // 年度の列は 4 列目、講義の属性の列は 5 列目から
    private static final int YEAR_COLUMN = 3;
    private static final int FIRST_ATTRIBUTE = 4;
    private static final int SAMPLES = 3;

    /**
     * 登録する 1 件（チェックしたあとの値）。
     *
     * @param code   講義コード（全角を半角にしたもの）
     * @param name   講義名
     * @param note   備考（改行を LF にそろえたもの。なければ {@code null}）
     * @param year   講義の年度
     * @param values 講義の属性（属性番号 → 選択肢コード。登録されている形に直したもの）
     */
    record Entry(String code, String name, String note, int year, Map<Integer, String> values) {
    }

    private final LectureRepository lectures;
    private final AttributeRepository attributes;
    private final CodeRuleDirectory codeRules;
    private final TenantCalendar calendar;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param lectures   講義のリポジトリ
     * @param attributes 属性を読むリポジトリ
     * @param codeRules  講義コードのルールを読む部品
     * @param calendar   今の年度を読む部品（見本の行に使う）
     * @param limits     アップロードの上限
     */
    LectureCsv(LectureRepository lectures, AttributeRepository attributes, CodeRuleDirectory codeRules,
            TenantCalendar calendar, CsvUploadLimits limits) {
        this.lectures = lectures;
        this.attributes = attributes;
        this.codeRules = codeRules;
        this.calendar = calendar;
        this.limits = limits;
    }

    @Override
    public String subject() {
        return "講義";
    }

    @Override
    public String listPath() {
        return "/lectures";
    }

    @Override
    public String fileName() {
        return "lectures";
    }

    @Override
    public CsvUploadLimits.Limit limit() {
        return limits.lectures();
    }

    @Override
    public Optional<String> insertAll(TenantContext tenant, List<Entry> rows) {
        lectures.insertAll(tenant, rows);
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
        return columns(attributes.findCatalog(tenant, AttributeTarget.LECTURE), codeRules.lectureCode(tenant));
    }

    private static List<CsvUpload.Column> columns(AttributeCatalog catalog, CodeRule rule) {
        List<CsvUpload.Column> columns = new ArrayList<>(List.of(
                new CsvUpload.Column("講義コード", true, rule.description()),
                new CsvUpload.Column("講義名", true, LectureController.NAME_MAX + " 文字まで"),
                new CsvUpload.Column("備考", false, FormText.NOTE_MAX + " 文字まで（改行を使える）"),
                new CsvUpload.Column("年度", true,
                        LectureController.YEAR_MIN + "〜" + LectureController.YEAR_MAX + " の数字（属性の年度とは別）")));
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
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        return CsvUpload.showForm(model, subject(), listPath(), columns(catalog, codeRules.lectureCode(tenant)),
                List.of(), AttributeCsv.choices(catalog), errors, limits, limit());
    }

    /**
     * テンプレートファイルの見本の 3 行を作る。
     *
     * <p>講義コードはテナントのルールに合わせ（{@code CodeRule.example}。例：SAMPLE001）、年度は今の年度（DB の CURDATE。4 月始まり）、
     * 属性は木にある組み合わせと、コードに年度の数字を含む選択肢にする（{@link AttributeCatalog#samples}）。
     *
     * @param tenant ログインしている人のテナント
     * @return 見本の行
     */
    @Override
    public List<List<String>> samples(TenantContext tenant) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        CodeRule rule = codeRules.lectureCode(tenant);
        int year = calendar.currentFiscalYear(tenant);
        List<Map<Integer, String>> values = catalog.samples(SAMPLES, String.valueOf(year));
        List<List<String>> samples = new ArrayList<>();
        for (int i = 0; i < SAMPLES; i++) {
            List<String> sample = new ArrayList<>(List.of(rule.example(i + 1), "サンプル講義" + "１２３".charAt(i),
                    "", String.valueOf(year)));
            sample.addAll(AttributeCsv.sample(catalog, values.get(i)));
            samples.add(sample);
        }
        return samples;
    }

    /**
     * 講義データのダウンロードの行を作る（テンプレートファイルと同じ列）。
     *
     * <p>講義コード・講義名・備考・講義の年度と、講義の属性の選択肢コード（値のない欄・年度のない講義は空）。
     * 列がテンプレートファイルと同じなので、直してアップロードの見本にできる（すでにある講義コードは、アップロードではエラーになる）。
     *
     * @param tenant ログインしている人のテナント
     * @param rows   講義（一覧と同じ条件で読んだもの）
     * @return CSV のデータの行
     */
    List<List<String>> records(TenantContext tenant, List<LectureRow> rows) {
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        // 一覧の行には備考がないので、講義コード（小文字）→ 備考 を別に読む
        Map<String, String> notes = lectures.findNotes(tenant);
        List<List<String>> records = new ArrayList<>();
        for (LectureRow row : rows) {
            String note = notes.get(row.lectureCode().toLowerCase(Locale.ROOT));
            List<String> record = new ArrayList<>(List.of(row.lectureCode(), row.lectureName(),
                    note == null ? "" : note, row.fiscalYear() == null ? "" : String.valueOf(row.fiscalYear())));
            catalog.definitions().forEach(d -> record.add(row.attr(d.attrNo()) == null ? "" : row.attr(d.attrNo())));
            records.add(record);
        }
        return records;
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
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        CodeRule rule = codeRules.lectureCode(tenant);
        List<CsvUpload.Column> columns = columns(catalog, rule);
        CsvUpload.Read read = CsvUpload.read(text, columns.stream().map(CsvUpload.Column::name).toList(),
                limits.lectures().maxRows());
        if (!read.errors().isEmpty()) {
            return new CsvUpload.Checked<>(List.of(), List.of(), read.errors());
        }
        Set<String> existing = lectures.existingCodes(tenant, read.rows().stream()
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
            if (!rule.matches(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), "講義コード「" + code + "」は、" + rule.description()
                        + "で書いてください。"));
            } else if (seen.containsKey(code.toLowerCase(Locale.ROOT))) {
                errors.add(CsvUpload.lineError(row.lineNo(), "講義コード「" + code + "」は、"
                        + seen.get(code.toLowerCase(Locale.ROOT)) + " 行目と同じです。"));
            } else if (CodeStart.isSymbol(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), CodeStart.message("講義コード", code)));
            } else if (ReservedCodes.contains(code)) {
                errors.add(CsvUpload.lineError(row.lineNo(), ReservedCodes.message("講義コード", code)));
            } else if (existing.contains(code.toLowerCase(Locale.ROOT))) {
                errors.add(CsvUpload.lineError(row.lineNo(), "講義コード「" + code + "」は、すでに登録されています。"));
            }
            seen.putIfAbsent(code.toLowerCase(Locale.ROOT), row.lineNo());
            String name = FormText.clean(row.get(1));
            String note = FormText.note(row.get(2));
            Integer year = LectureController.parseNumber(CsvUpload.code(row.get(YEAR_COLUMN)),
                    LectureController.YEAR_MIN, LectureController.YEAR_MAX);
            LectureController.validateName(name).or(() -> Optional.ofNullable(FormText.noteError(note)))
                    .or(() -> LectureController.validateYear(year))
                    .ifPresent(e -> errors.add(CsvUpload.lineError(row.lineNo(), e)));
            Map<Integer, String> values = AttributeCsv.read(catalog, row, FIRST_ATTRIBUTE, errors);
            if (errors.size() == before) {
                entries.add(new Entry(code, name, note, year, values));
                List<String> shown = new ArrayList<>(List.of(String.valueOf(row.lineNo()), code, name,
                        note == null ? "" : note, String.valueOf(year)));
                shown.addAll(AttributeCsv.preview(catalog, values));
                preview.add(shown);
            }
        }
        return errors.isEmpty() ? new CsvUpload.Checked<>(entries, preview, List.of())
                : new CsvUpload.Checked<>(List.of(), List.of(), errors);
    }
}
