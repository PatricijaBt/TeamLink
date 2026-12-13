package com.fabula.api.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.fabula.api.support.Api;
import com.fabula.api.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;

class DemoSeederTest extends IntegrationTest {
    @Autowired ApplicationContext context;

    @Test
    void seedsOnceAndTheDemoUsersCanLogIn() throws Exception {
        DemoSeeder seeder = context.getAutowireCapableBeanFactory().createBean(DemoSeeder.class);
        seeder.run(null);
        seeder.run(null); // idempotent

        var login = anon().post("/api/v1/auth/login", Map.of("email", "alice@fabula.demo", "password", DemoSeeder.PASSWORD));
        assertThat(login.str("$.status")).isEqualTo("AUTHENTICATED");
        Api alice = new Api(mvc, login.str("$.session.token"));
        String ws = "/api/v1/workspaces/" + login.str("$.session.workspace.id");
        var mine = alice.get(ws + "/channels");
        assertThat(mine.<String>list("$.channels[*].name")).containsExactly("general", "project-x", "random");
        assertThat(mine.<String>list("$.archivedChannels[*].name")).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM workspace").query(Long.class).single()).isEqualTo(1);
    }
}
