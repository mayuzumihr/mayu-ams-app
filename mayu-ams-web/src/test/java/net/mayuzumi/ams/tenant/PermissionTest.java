package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.web.ForbiddenException;

/**
 * 立場の権限レベルと、できる操作（Permission）の対応。
 * NEEC の 4 つの立場（レベル 1・2・3・5）でできる操作が今までと変わらないことと、レベル 4・6 でできる操作を確かめる。
 * 講義担当の追加・削除（INSTRUCTORS_ASSIGN）は、レベルではなく「講義担当者を操作できる」で決まる。
 */
class PermissionTest {

    private static final Role ADMIN = new Role("ADMIN", "システム管理者", 1, true, true, 1, 1, 0, 0);
    private static final Role STAFF = new Role("STAFF", "事務職員", 2, true, true, 2, 3, 0, 0);
    private static final Role MANAGER = new Role("MANAGER", "管理職教員", 3, true, true, 4, 5, 0, 0);
    private static final Role VIEWER = new Role("VIEWER", "参照できる教員", 4, false, true, 4, 5, 0, 0);
    private static final Role TEACHER = new Role("TEACHER", "一般教員", 5, false, true, 4, 5, 0, 0);
    private static final Role READER = new Role("READER", "参照だけの教員", 6, false, true, 4, 5, 0, 0);

    @Test
    void adminCanDoEverything() {
        assertThat(allowed(ADMIN)).isEqualTo(EnumSet.allOf(Permission.class));
    }

    @Test
    void staffCannotUseSettingsAndUsers() {
        assertThat(allowed(STAFF)).containsExactlyInAnyOrder(Permission.LECTURES_EDIT, Permission.STUDENTS_EDIT,
                Permission.INSTRUCTORS_ASSIGN, Permission.ALL_LECTURES_EDIT, Permission.ALL_LECTURES_VIEW,
                Permission.ALL_STUDENTS_VIEW, Permission.OWN_LECTURES_EDIT);
    }

    @Test
    void managerSeesAndEntersEverythingButCannotEditData() {
        assertThat(allowed(MANAGER)).containsExactlyInAnyOrder(Permission.INSTRUCTORS_ASSIGN,
                Permission.ALL_LECTURES_EDIT, Permission.ALL_LECTURES_VIEW, Permission.ALL_STUDENTS_VIEW,
                Permission.OWN_LECTURES_EDIT);
    }

    // レベル 4：担当以外の講義・すべての学生は見るだけ。担当の講義の出席は入力できる（「講義担当者を操作できる」なし）
    @Test
    void viewerSeesEverythingButEditsOnlyOwnLectures() {
        assertThat(allowed(VIEWER)).containsExactlyInAnyOrder(Permission.ALL_LECTURES_VIEW,
                Permission.ALL_STUDENTS_VIEW, Permission.OWN_LECTURES_EDIT);
    }

    @Test
    void teacherEditsOnlyOwnLectures() {
        assertThat(allowed(TEACHER)).containsExactly(Permission.OWN_LECTURES_EDIT);
    }

    // レベル 6：担当の講義を見るだけ
    @Test
    void readerHasNoPermission() {
        assertThat(allowed(READER)).isEmpty();
    }

    // 上のレベルは下のレベルのできることをすべて持つ
    @Test
    void upperLevelHasEverythingOfLowerLevel() {
        List<Role> roles = List.of(ADMIN, STAFF, MANAGER, VIEWER, TEACHER, READER);
        for (int i = 0; i + 1 < roles.size(); i++) {
            assertThat(allowed(roles.get(i))).containsAll(allowed(roles.get(i + 1)));
        }
    }

    // 1〜6 でない値（列が変わる前のセッションの 0 など）は、どの操作もできない
    @Test
    void unknownLevelHasNoPermission() {
        assertThat(allowed(new Role("X", "x", 0, true, true, 0, 0, 0, 0))).isEmpty();
        assertThat(allowed(new Role("X", "x", 7, true, true, 0, 0, 0, 0))).isEmpty();
        assertThat(allowed(new Role("X", "x", -1, true, true, 0, 0, 0, 0))).isEmpty();
    }

    // 講義を担当することができるか・リストで必ず選ぶ属性は、操作の判定に関係しない
    @Test
    void otherColumnsDoNotChangePermissions() {
        Role notAssignable = new Role("X", "x", 2, true, false, 0, 0, 0, 0);
        assertThat(allowed(notAssignable)).isEqualTo(allowed(STAFF));
    }

    // 「講義担当者を操作できる」は、権限レベルと関係なく、講義担当の追加・削除だけを決める
    @Test
    void managesInstructorsDecidesOnlyInstructorAssignment() {
        Role adminWithout = new Role("X", "x", 1, false, true, 0, 0, 0, 0);
        assertThat(allowed(adminWithout)).isEqualTo(EnumSet.complementOf(EnumSet.of(Permission.INSTRUCTORS_ASSIGN)));
        Role readerWith = new Role("X", "x", 6, true, true, 0, 0, 0, 0);
        assertThat(allowed(readerWith)).containsExactly(Permission.INSTRUCTORS_ASSIGN);
        Role teacherWith = new Role("X", "x", 5, true, true, 0, 0, 0, 0);
        assertThat(allowed(teacherWith)).containsExactlyInAnyOrder(Permission.INSTRUCTORS_ASSIGN,
                Permission.OWN_LECTURES_EDIT);
    }

    // 講義・学生のデータを変えられるレベルは、すべての講義・学生を見られる（変更・削除の処理は、見られるかを確かめないため）
    @Test
    void dataEditorsCanSeeEverything() {
        for (PermissionLevel level : PermissionLevel.values()) {
            Role role = Role.ofLevel(level);
            if (role.can(Permission.LECTURES_EDIT)) {
                assertThat(role.can(Permission.ALL_LECTURES_VIEW)).as("レベル %d", level.value()).isTrue();
            }
            if (role.can(Permission.STUDENTS_EDIT)) {
                assertThat(role.can(Permission.ALL_STUDENTS_VIEW)).as("レベル %d", level.value()).isTrue();
            }
        }
    }

    // レベルで決めない操作（講義担当の追加・削除）のレベルは聞けない。仮の役割は、レベルだけで操作が決まる
    @Test
    void maxLevelRejectsInstructorAssignmentAndOfLevelUsesOnlyTheLevel() {
        assertThatThrownBy(() -> Role.maxLevel(Permission.INSTRUCTORS_ASSIGN))
                .isInstanceOf(IllegalArgumentException.class);
        List<Role> roles = List.of(ADMIN, STAFF, MANAGER, VIEWER, TEACHER, READER);
        for (Role role : roles) {
            Set<Permission> expected = allowed(role);
            expected.remove(Permission.INSTRUCTORS_ASSIGN);
            assertThat(allowed(Role.ofLevel(PermissionLevel.of(role.permissionLevel()).orElseThrow())))
                    .isEqualTo(expected);
        }
    }

    @Test
    void requireThrowsForbiddenOnlyWhenNotAllowed() {
        CurrentUser manager = user("m1", MANAGER);
        assertThatCode(() -> manager.require(Permission.INSTRUCTORS_ASSIGN)).doesNotThrowAnyException();
        assertThatThrownBy(() -> manager.require(Permission.LECTURES_EDIT)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> manager.require(Permission.SETTINGS_MANAGE)).isInstanceOf(ForbiddenException.class);
    }

    // 絞るユーザー ID：すべてを見られる立場（レベル 1〜4）は null（テナントのすべて）、そうでなければ自分
    @Test
    void viewerIdIsNullOnlyForWholeTenantRoles() {
        assertThat(user("a1", ADMIN).lectureViewerId()).isNull();
        assertThat(user("a1", ADMIN).studentViewerId()).isNull();
        assertThat(user("m1", MANAGER).lectureViewerId()).isNull();
        assertThat(user("m1", MANAGER).studentViewerId()).isNull();
        assertThat(user("v1", VIEWER).lectureViewerId()).isNull();
        assertThat(user("v1", VIEWER).studentViewerId()).isNull();
        assertThat(user("t1", TEACHER).lectureViewerId()).isEqualTo("t1");
        assertThat(user("t1", TEACHER).studentViewerId()).isEqualTo("t1");
        assertThat(user("r1", READER).lectureViewerId()).isEqualTo("r1");
        assertThat(user("r1", READER).studentViewerId()).isEqualTo("r1");
    }

    private static Set<Permission> allowed(Role role) {
        Set<Permission> set = EnumSet.noneOf(Permission.class);
        for (Permission p : Permission.values()) {
            if (role.can(p)) {
                set.add(p);
            }
        }
        return set;
    }

    private static CurrentUser user(String userId, Role role) {
        return new CurrentUser(null, userId, userId, null, CurrentUser.LOCAL_IDP, role);
    }
}
