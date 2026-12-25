package io.github.sudoitir.rahdar.feature.apitokens;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.kernel.security.PermissionHolders;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.support.AccountIntegrationTest;
import io.github.sudoitir.rahdar.support.Browser;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A service account over real HTTP: an administrator creates it and its keys, and nobody can sign in to it. */
class ServiceAccountIntegrationTest extends AccountIntegrationTest {

    private static final String ACCOUNTS = "/api/v1/service-accounts";

    @Autowired
    PermissionHolders holders;

    private static UUID create(Browser admin, String name) throws Exception {
        var created = admin.post(ACCOUNTS, "{\"name\":\"%s\"}".formatted(name));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return UUID.fromString(JsonPath.read(created.body(), "$.id"));
    }

    private static String keysOf(UUID account) {
        return "/api/v1/tokens/service-accounts/" + account;
    }

    /** Gives the account the role of the user, who holds one that can do everything. */
    private void sameRoleAs(UUID user, UUID account) {
        UUID role = userRoles.findByIdUserId(user).getFirst().getRoleId();
        userRoles.save(new UserRoleEntity(account, role, "GLOBAL", ScopeIds.GLOBAL));
    }

    private int withKey(String key, String path) throws Exception {
        return browser()
                .send("GET", path, null, "Authorization", "Bearer " + key)
                .statusCode();
    }

    @Test
    void itsKeyActsAsTheAccountUntilTheAccountIsDisabled() throws Exception {
        UUID adminId = newAdministrator("sa-admin");
        Browser admin = signedIn("sa-admin");
        UUID account = create(admin, "sa-deploy");
        sameRoleAs(adminId, account);

        var minted = admin.post(keysOf(account), mintBody("pipeline"));

        assertThat(minted.statusCode()).as(minted.body()).isEqualTo(201);
        assertThat(JsonPath.<String>read(minted.body(), "$.token.owner")).isEqualTo("sa-deploy");
        String key = JsonPath.read(minted.body(), "$.value");
        var me = browser().send("GET", ME, null, "Authorization", "Bearer " + key);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).contains("sa-deploy");

        var disabled = admin.send("PUT", "/api/v1/users/" + account + "/disabled", "{\"disabled\":true}");
        assertThat(disabled.statusCode()).as(disabled.body()).isEqualTo(200);
        assertThat(withKey(key, ME)).isEqualTo(401);
    }

    @Test
    void nobodySignsInToItAndItIsNotListedAsAUser() throws Exception {
        newAdministrator("sa-lister");
        Browser admin = signedIn("sa-lister");
        create(admin, "sa-nologin");

        assertThat(login(browser(), "sa-nologin").statusCode()).isEqualTo(401);
        assertThat(usernames(admin)).contains("sa-lister").doesNotContain("sa-nologin");
        String listed = admin.send("GET", ACCOUNTS + "?size=500", null).body();
        assertThat(JsonPath.<List<String>>read(listed, "$..[?(@.name=='sa-nologin')].createdBy"))
                .containsExactly("sa-lister");
    }

    /** Of every page: the tests of a run share a database of many users. */
    private static List<String> usernames(Browser admin) throws Exception {
        List<String> names = new ArrayList<>();
        String users;
        int page = 1;
        do {
            users = admin.send("GET", "/api/v1/users?size=500&page=" + page++, null)
                    .body();
            names.addAll(JsonPath.<List<String>>read(users, "$.data[*].username"));
        } while (JsonPath.<Boolean>read(users, "$.hasNext"));
        return names;
    }

    @Test
    void itIsNeverCountedAmongThePeopleWhoHoldAPermission() throws Exception {
        UUID adminId = newAdministrator("sa-holder");
        UUID account = create(signedIn("sa-holder"), "sa-not-a-person");
        sameRoleAs(adminId, account);

        assertThat(holders.holders(null, Permissions.USER_ADMIN, 10_000))
                .contains(adminId)
                .doesNotContain(account);
    }

    @Test
    void aKeyManagesNoKeysAndSomeoneWithoutUserAdministrationManagesNone() throws Exception {
        UUID adminId = newAdministrator("sa-guard");
        Browser admin = signedIn("sa-guard");
        UUID account = create(admin, "sa-guarded");
        sameRoleAs(adminId, account);
        String key =
                JsonPath.read(admin.post(keysOf(account), mintBody("first")).body(), "$.value");
        newUser("sa-nobody");
        Browser nobody = signedIn("sa-nobody");

        var byKey = browser().send("POST", keysOf(account), mintBody("second"), "Authorization", "Bearer " + key);

        var accountByKey =
                browser().send("POST", ACCOUNTS, "{\"name\":\"sa-chained\"}", "Authorization", "Bearer " + key);

        assertThat(problem(byKey)).endsWith("/session-required");
        assertThat(problem(accountByKey)).endsWith("/session-required");
        assertThat(nobody.post(keysOf(account), mintBody("third")).statusCode()).isEqualTo(403);
        assertThat(nobody.status("GET", keysOf(account))).isEqualTo(403);
        assertThat(nobody.post(ACCOUNTS, "{\"name\":\"sa-refused\"}").statusCode())
                .isEqualTo(403);
    }

    @Test
    void theseEndpointsReachNoPersonsKeys() throws Exception {
        UUID adminId = newAdministrator("sa-person");
        Browser admin = signedIn("sa-person");
        String own = JsonPath.read(admin.post("/api/v1/tokens", mintBody("own")).body(), "$.token.id");

        assertThat(admin.post(keysOf(adminId), mintBody("for a person")).statusCode())
                .isEqualTo(404);
        assertThat(admin.status("GET", keysOf(adminId))).isEqualTo(404);
        assertThat(admin.status("DELETE", keysOf(adminId) + "/" + own)).isEqualTo(404);
    }

    @Test
    void everyoneWhoSawASecretIsRecordedAndTheAuditNamesTheAccount() throws Exception {
        UUID first = newAdministrator("sa-first");
        UUID second = newAdministrator("sa-second");
        Browser one = signedIn("sa-first");
        UUID account = create(one, "sa-shared");
        String token =
                JsonPath.read(one.post(keysOf(account), mintBody("shared")).body(), "$.token.id");

        var rotated = signedIn("sa-second").post(keysOf(account) + "/" + token + "/rotate", null);

        assertThat(rotated.statusCode()).as(rotated.body()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT unnest(shown_to) FROM api_token WHERE id = ?")
                        .param(UUID.fromString(token))
                        .query(UUID.class)
                        .list())
                .containsExactly(first, second);
        assertThat(jdbc.sql("SELECT action FROM audit_event WHERE params->>'owner' = 'sa-shared' ORDER BY action")
                        .query(String.class)
                        .list())
                .containsExactly("TOKEN_CREATE", "TOKEN_ROTATE");
    }

    @Test
    void aRoleThatNeedsASecondFactorAsksItOfWhoeverMakesTheKey() throws Exception {
        newAdministrator("sa-mfa");
        Browser password = signedIn("sa-mfa");
        UUID account = create(password, "sa-strict");
        requireMfa(account);

        var refused = password.post(keysOf(account), mintBody("early"));
        Enrolled enrolled = enrol(password);
        var allowed = signedInWithSecondFactor("sa-mfa", enrolled).post(keysOf(account), mintBody("verified"));

        assertThat(problem(refused)).endsWith("/mfa-required");
        assertThat(allowed.statusCode()).as(allowed.body()).isEqualTo(201);
        assertThat(withKey(JsonPath.read(allowed.body(), "$.value"), ME)).isEqualTo(200);
    }
}
