package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.tenant.UserDirectory.UserRow;

class LoginServiceTest {

    private static final String SUBJECT = "1001";
    private static final String EMAIL = "mayuzumihr@g.neec.ac.jp";

    private final TenantDirectory tenants = mock(TenantDirectory.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final LoginService login = new LoginService(tenants, users);
    private final TenantContext neec = new TenantContext("NEEC");

    private static IdpConfig google(String matchType) {
        return new IdpConfig("GOOGLE", "GOOGLE", "OIDC", "Google", 1, "https://accounts.google.com", "client",
                "ams-google-client-secret", "openid email profile", "sub", matchType,
                "CLAIM".equals(matchType) ? "email" : null, "g.neec.ac.jp", true, "google.svg");
    }

    private static Map<String, Object> claims(Object emailVerified, String hd) {
        return Map.of("sub", SUBJECT, "email", EMAIL, "email_verified", emailVerified, "hd", hd);
    }

    private static final Role ADMIN = new Role("ADMIN", "システム管理者", 1, true, false, 0, 0, 0, 0);
    private static final Role STAFF = new Role("STAFF", "事務職員", 2, true, false, 0, 0, 0, 0);
    private static final Role TEACHER = new Role("TEACHER", "一般教員", 5, false, true, 0, 0, 0, 0);

    private static UserRow mayuzumi(Role role) {
        return new UserRow("mayuzumihr", "黛", "黛 宏明", EMAIL, role);
    }

    @Test
    void loginBySubject() {
        when(users.findUserIdBySubject(neec, "GOOGLE", SUBJECT)).thenReturn(Optional.of("mayuzumihr"));
        when(users.findUser(neec, "mayuzumihr")).thenReturn(Optional.of(mayuzumi(ADMIN)));

        Optional<CurrentUser> user = login.login(neec, google("CLAIM"), claims(true, "g.neec.ac.jp"));

        assertThat(user).contains(new CurrentUser(neec, "mayuzumihr", "黛 宏明", EMAIL, "GOOGLE", ADMIN));
        verify(users, never()).linkByMatchValue(any(), anyString(), anyString(), anyString());
    }

    @Test
    void firstLoginLinksByEmail() {
        when(users.linkByMatchValue(neec, "GOOGLE", EMAIL, SUBJECT)).thenReturn(Optional.of("mayuzumihr"));
        when(users.findUser(neec, "mayuzumihr")).thenReturn(Optional.of(mayuzumi(ADMIN)));

        Optional<CurrentUser> user = login.login(neec, google("CLAIM"), claims(true, "g.neec.ac.jp"));

        assertThat(user).isPresent();
        verify(users).linkByMatchValue(neec, "GOOGLE", EMAIL, SUBJECT);
    }

    @Test
    void unverifiedEmailIsRejectedBeforeAnyLookup() {
        assertThat(login.login(neec, google("CLAIM"), claims(false, "g.neec.ac.jp"))).isEmpty();
        verifyNoInteractions(users);
    }

    @Test
    void otherDomainIsRejectedBeforeAnyLookup() {
        assertThat(login.login(neec, google("CLAIM"), claims(true, "example.com"))).isEmpty();
        verifyNoInteractions(users);
    }

    @Test
    void subjectOnlyIdpDoesNotMatchByEmail() {
        assertThat(login.login(neec, google("SUBJECT"), claims(true, "g.neec.ac.jp"))).isEmpty();
        verify(users, never()).linkByMatchValue(any(), anyString(), anyString(), anyString());
    }

    @Test
    void unregisteredAccountIsRejected() {
        assertThat(login.login(neec, google("CLAIM"), claims(true, "g.neec.ac.jp"))).isEmpty();
    }

    @Test
    void reloadPicksUpRoleChange() {
        CurrentUser saved = new CurrentUser(neec, "mayuzumihr", "黛 宏明", EMAIL, "GOOGLE", TEACHER);
        when(users.hasLinkedIdentity(neec, "mayuzumihr", "GOOGLE", "sub-1")).thenReturn(true);
        when(users.findUser(neec, "mayuzumihr")).thenReturn(Optional.of(mayuzumi(STAFF)));

        assertThat(login.reload(saved, "sub-1")).map(CurrentUser::role).contains(STAFF);
    }

    @Test
    void reloadEndsWhenIdentityIsRemoved() {
        CurrentUser saved = new CurrentUser(neec, "mayuzumihr", "黛 宏明", EMAIL, "GOOGLE", ADMIN);
        // 登録が削除されたとき、別のアカウントで結び付け直されたとき（UserDirectory がアカウント ID を比べる）
        when(users.hasLinkedIdentity(neec, "mayuzumihr", "GOOGLE", "sub-1")).thenReturn(false);

        assertThat(login.reload(saved, "sub-1")).isEmpty();
        verify(users, never()).findUser(any(), anyString());
    }
}
