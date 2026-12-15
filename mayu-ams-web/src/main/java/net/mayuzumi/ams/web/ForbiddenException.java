package net.mayuzumi.ams.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 立場として許されていない操作のときの例外（HTTP の 403）。
 *
 * <p>立場でできることは {@code CurrentUser.require} で確かめ、できなければこの例外にする。
 * 見る権限のないデータは、存在を知らせないように {@link NotFoundException}（404）にする。
 */
@ResponseStatus(HttpStatus.FORBIDDEN)
public class ForbiddenException extends RuntimeException {

    /**
     * 例外を作る（メッセージは持たない、画面にも出さない）。
     */
    public ForbiddenException() {
    }
}
