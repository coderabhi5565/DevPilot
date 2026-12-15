package devPilot.backend.services.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Regression tests: the injected RestClient.Builder is an application-wide singleton.
 * GithubApiClient used to configure it in place on every call, so the shared builder kept
 * the last user's GitHub token (any other client built from it would send that token) and
 * concurrent requests from two users could build a client with each other's token.
 * It must clone the builder per call and leave the shared one untouched.
 */
class GithubApiClientTest {

    private static final String TREE_URL = "https://api.github.com/repos/o/r/git/trees/main?recursive=1";

    @Test
    void getRepoTree_doesNotLeakAuthorizationHeaderAcrossCalls() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GithubApiClient client = new GithubApiClient(builder);

        server.expect(ExpectedCount.once(), requestTo(TREE_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-A"))
                .andExpect(request -> assertThat(request.getHeaders().get("Authorization"))
                        .as("Authorization values on first request")
                        .containsExactly("Bearer token-A"))
                .andRespond(withSuccess("{\"tree\":[]}", MediaType.APPLICATION_JSON));

        server.expect(ExpectedCount.once(), requestTo(TREE_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer token-B"))
                .andExpect(request -> assertThat(request.getHeaders().get("Authorization"))
                        .as("Authorization values on second request")
                        .containsExactly("Bearer token-B"))
                .andRespond(withSuccess("{\"tree\":[]}", MediaType.APPLICATION_JSON));

        client.getRepoTree("token-A", "o", "r", "main");
        client.getRepoTree("token-B", "o", "r", "main");

        server.verify();
    }

    @Test
    void getRepoTree_leavesSharedBuilderUntouched() {
        RestClient.Builder shared = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(shared).build();
        GithubApiClient client = new GithubApiClient(shared);

        server.expect(ExpectedCount.once(), requestTo(TREE_URL))
                .andRespond(withSuccess("{\"tree\":[]}", MediaType.APPLICATION_JSON));
        // A second, unrelated client built later from the same shared builder.
        server.expect(ExpectedCount.once(), requestTo("https://example.com/other"))
                .andExpect(request -> assertThat(request.getHeaders().containsHeader("Authorization"))
                        .as("shared builder must not carry a user's GitHub token")
                        .isFalse())
                .andRespond(withSuccess());

        client.getRepoTree("token-A", "o", "r", "main");
        shared.build().get().uri("https://example.com/other").retrieve().toBodilessEntity();

        server.verify();
    }
}
