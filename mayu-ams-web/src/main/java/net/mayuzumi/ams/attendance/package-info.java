/**
 * 出席：出席の入力・保存、出席の一覧、出席の CSV ファイル（2026-12-14 に {@code lecture}・{@code bulk} パッケージから分けた）。
 *
 * <p>URL は今までどおり講義・学生・ファイル操作の下（{@code /lectures/{講義コード}/periods}・{@code …/attendances}、
 * {@code /students/{学籍番号}/attendances}）。講義を見られるか・変えられるかは {@code lecture} パッケージの
 * {@link net.mayuzumi.ams.lecture.LectureGuard} で決め、このパッケージは {@code lecture} を使う側（{@code lecture} からこのパッケージは使わない）。
 *
 * <p>出席の入力は 4 つ：
 * <ul>
 *   <li>時限ごとの画面（{@link net.mayuzumi.ams.attendance.PeriodController}。実施日・時限の追加・変更・削除と、同じ日のほかの時限への「コピーして保存」も）</li>
 *   <li>講義の出席の一覧（{@link net.mayuzumi.ams.attendance.AttendanceGridController}。学生が縦、実施日・時限が横）</li>
 *   <li>学生の出席の一覧（{@link net.mayuzumi.ams.attendance.StudentAttendanceGridController}。講義が縦、実施日・時限が横）</li>
 *   <li>出席の CSV ファイルのアップロード</li>
 * </ul>
 * 出席の行がない学生は未入力の区分として扱う。保存は {@link net.mayuzumi.ams.attendance.AttendanceRepository}。
 *
 * <p>出席の CSV のアップロードは 2 つの機能：
 * <ul>
 *   <li>講義ごと（講義の詳細から。{@link net.mayuzumi.ams.attendance.AttendanceCsvController}）：1 つの講義で完結し、
 *       1 行でもエラーがあれば 1 件も登録しない。講義にない実施日・時限は追加する</li>
 *   <li>講義をまたぐもの（{@link net.mayuzumi.ams.attendance.AttendanceFileUploadFlow}）：講義ごとにまとめて確かめ、エラーのない講義だけを登録する。
 *       入口はファイル操作の一括アップロード（{@code bulk.BulkAttendanceController}）と、学生の詳細（学籍番号をその学生に限る。
 *       {@link net.mayuzumi.ams.attendance.StudentAttendanceCsvController}）</li>
 * </ul>
 * どちらも列は同じ 5 列（{@link net.mayuzumi.ams.attendance.AttendanceCsv#COLUMNS}）で、1 つの講義の分の確かめと保存は
 * {@link net.mayuzumi.ams.attendance.LectureAttendanceUpload} が共通に行う。
 */
package net.mayuzumi.ams.attendance;
