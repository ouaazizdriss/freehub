package com.freelancehub.support;

import com.freelancehub.TestcontainersConfiguration;
import com.freelancehub.shared.Role;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** Base des tests d'API : base PostgreSQL de test, MockMvc, jetons locaux et fixtures. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class ApiTest {

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcClient jdbc;
    protected Fixtures fx;

    @BeforeEach
    void setUpFixtures() {
        fx = new Fixtures(jdbc);
    }

    protected String userWith(Role role, String name) {
        return fx.user(name, role);
    }

    /** Requête authentifiée en tant qu'utilisateur (version de session courante). */
    protected <B extends AbstractMockHttpServletRequestBuilder<B>> B as(String userId, B req) {
        return req.header("Authorization", "Bearer " + TestTokens.dev(userId, fx.sessionVersion(userId)));
    }

    protected <B extends AbstractMockHttpServletRequestBuilder<B>> B json(String userId, B req, String body) {
        return as(userId, req).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
