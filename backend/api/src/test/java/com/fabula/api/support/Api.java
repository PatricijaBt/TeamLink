package com.fabula.api.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Small HTTP client for tests: calls the API through MockMvc with an optional bearer token. */
public class Api {
    private final MockMvc mvc;
    private final String token;

    public Api(MockMvc mvc, String token) {
        this.mvc = mvc;
        this.token = token;
    }

    public record Res(int status, String body) {
        @SuppressWarnings("unchecked")
        public <T> T json(String path) {
            return (T) JsonPath.read(body, path);
        }

        public String str(String path) {
            Object v = JsonPath.read(body, path);
            return v == null ? null : v.toString();
        }

        public String code() {
            return str("$.code");
        }

        public <T> List<T> list(String path) {
            return JsonPath.read(body, path);
        }
    }

    public Res get(String url) { return call(HttpMethod.GET, url, null); }
    public Res post(String url) { return call(HttpMethod.POST, url, null); }
    public Res post(String url, Object body) { return call(HttpMethod.POST, url, body); }
    public Res patch(String url, Object body) { return call(HttpMethod.PATCH, url, body); }
    public Res put(String url) { return call(HttpMethod.PUT, url, null); }
    public Res put(String url, Object body) { return call(HttpMethod.PUT, url, body); }
    public Res delete(String url) { return call(HttpMethod.DELETE, url, null); }
    public Res delete(String url, Object body) { return call(HttpMethod.DELETE, url, body); }

    public Res call(HttpMethod method, String url, Object body) {
        try {
            MockHttpServletRequestBuilder b = request(method, java.net.URI.create(url));
            if (token != null) b.header("Authorization", "Bearer " + token);
            if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(Json.write(body));
            MvcResult r = mvc.perform(b).andReturn();
            return new Res(r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
