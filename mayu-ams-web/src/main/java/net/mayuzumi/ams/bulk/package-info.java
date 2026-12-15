/**
 * 上部メニュー「ファイル操作」（{@code /bulk}）：ファイルでまとめて行う操作（出席の一括アップロード・一括ダウンロード）。
 *
 * <p>使えるのは、担当の講義の出席を変えられる人（{@link net.mayuzumi.ams.tenant.Permission#OWN_LECTURES_EDIT}。権限レベル 1〜5）。
 * 一括アップロードで扱えるのは、その人が出席を変えられる講義だけ（講義ごとの出席の CSV と同じ。{@code LectureGuard.requireEdit}）。
 * 一括ダウンロードに入るのは、その人が見られる講義（権限レベル 4 は担当以外の見るだけの講義も。2026-12-04）。
 * 同じ人は同時に 1 つ・同時にする数の枠は、出席率リストの CSV と共通（{@code csvjob} パッケージ）。2026-12-02 に作り始めた。
 *
 * <p>一括アップロードの画面の流れと決まりは {@code attendance} パッケージ（{@link net.mayuzumi.ams.attendance.AttendanceFileUploadFlow}。
 * 学生の詳細からのアップロードと共通）で、このパッケージには入口の URL と、一括ダウンロードを置く。
 */
package net.mayuzumi.ams.bulk;
