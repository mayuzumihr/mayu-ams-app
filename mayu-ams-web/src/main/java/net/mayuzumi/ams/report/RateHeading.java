package net.mayuzumi.ams.report;

/**
 * 出席率リストの画面の表の列の見出し。
 *
 * <p>列の並びは画面の表のもので、{@code RateListController} の {@code headings} の 1 か所で決める。CSV の 1 行目も、画面と同じこの並びにする。
 *
 * @param name   見出しの文字（CSV の見出しも同じ文字）
 * @param number 数の列か（画面では右にそろえる。{@code app.css} の {@code .num}）
 */
record RateHeading(String name, boolean number) {
}
