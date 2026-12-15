package net.mayuzumi.ams.attendance;

import java.util.List;

import org.springframework.stereotype.Component;

import net.mayuzumi.ams.student.StudentDirectory;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 学生の詳細から使う出席の CSV ファイル（アップロード・出席データのダウンロード・テンプレート。2026-12-08。利用者の指示）のための、学生と出席の読み出し。
 *
 * <p>画面は {@link StudentAttendanceCsvController}（アップロードの流れは、ファイル操作の一括アップロードと共通の {@link AttendanceFileUploadFlow}）。
 * 見られる学生・出す講義の範囲は、学生の詳細・学生の出席の一覧（{@link StudentAttendanceGridController}）と同じにするため、その読み出しをここにまとめる
 * （学生は学生の詳細と同じ入口 {@link StudentDirectory} で読む。2026-12-09）。
 */
@Component
class StudentAttendanceFiles {

    /**
     * 学生（見出しに出す）。
     *
     * @param studentCode 学籍番号（登録されている形）
     * @param studentName 氏名
     */
    record StudentRef(String studentCode, String studentName) {
    }

    private final StudentAttendanceRepository repository;
    private final StudentDirectory students;
    private final AttendanceRepository attendances;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param repository  学生の出席の一覧で読むもの
     * @param students    見られる学生を読む入口（学生の詳細と共通）
     * @param attendances 出席のリポジトリ（出席区分の一覧）
     */
    StudentAttendanceFiles(StudentAttendanceRepository repository, StudentDirectory students,
            AttendanceRepository attendances) {
        this.repository = repository;
        this.students = students;
        this.attendances = attendances;
    }

    /**
     * アップロードの画面の「選択肢のコード」に出す、出席区分のコードと名前（講義の詳細からのアップロードと同じもの。表示順）。
     *
     * @param user ログインしている人
     * @return 出席区分の列の選択肢
     */
    List<CsvUpload.Choices> statusChoices(CurrentUser user) {
        List<CsvUpload.Choice> choices = attendances.findStatuses(user.tenant()).stream()
                .map(s -> new CsvUpload.Choice(s.statusCode(), s.statusName()))
                .toList();
        return List.of(new CsvUpload.Choices(AttendanceCsv.COLUMNS.getLast(), choices));
    }

    /**
     * 見られる学生を読む（学生の詳細の画面と同じ範囲）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号（大文字・小文字は区別しない）
     * @return 学生
     * @throws NotFoundException その学生がいないとき、見られない学生のとき
     */
    StudentRef requireStudent(CurrentUser user, String studentCode) {
        return students.findVisible(user.tenant(), studentCode, user.studentViewerId())
                .map(s -> new StudentRef(s.studentCode(), s.fullName()))
                .orElseThrow(NotFoundException::new);
    }

    /**
     * 学生の出席の行を読む（出席データのダウンロード。出す講義は学生の出席の一覧と同じ範囲）。
     *
     * @param user    ログインしている人
     * @param student 学生（{@link #requireStudent} で読んだもの）
     * @return 行（講義コード・実施日・時限・学籍番号・出席区分。講義コード・実施日・時限の順）
     */
    List<List<String>> records(CurrentUser user, StudentRef student) {
        return repository.findRecords(user.tenant(), student.studentCode(), user.lectureViewerId());
    }
}
