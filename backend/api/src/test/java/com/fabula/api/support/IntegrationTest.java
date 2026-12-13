package com.fabula.api.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Base class: the full application against the real PostgreSQL test database, emptied before each test. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {
    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected TestData data;

    @Autowired
    protected com.fabula.api.realtime.RealtimePublisher realtime;

    protected Api anon() {
        return new Api(mvc, null);
    }

    @BeforeEach
    void cleanDatabase() {
        String tables = String.join(", ", jdbc.sql("""
                SELECT quote_ident(tablename) FROM pg_tables
                WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'""")
                .query(String.class).list());
        if (!tables.isEmpty()) jdbc.sql("TRUNCATE " + tables + " RESTART IDENTITY CASCADE").update();
    }
}
