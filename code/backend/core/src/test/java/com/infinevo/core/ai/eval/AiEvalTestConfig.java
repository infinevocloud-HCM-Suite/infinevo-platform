package com.infinevo.core.ai.eval;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.azure.identity.AzureCliCredentialBuilder;
import com.infinevo.core.ai.AiModelClient;
import com.infinevo.core.ai.AzureOpenAiModelClient;
import com.infinevo.shared.audit.AuditIntegratorConfig;
import com.infinevo.shared.audit.AuditWriter;
import com.infinevo.shared.logging.CorrelationIdFilter;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * The beans the evaluation adds to the {@code PermissionGuardTestApp} context (W-114.23). Pulled in with
 * {@code @Import} by {@code AiGoldenSetEval} and {@code AiEvalRunnerIT} only; as a {@code @TestConfiguration} it is
 * left out of component scanning, so no other integration test ever holds these beans.
 *
 * <ul>
 *   <li>{@link RecordingModelClient}, the {@code @Primary} model client, around the real Azure OpenAI client when
 *       {@value #ENDPOINT} is set and around the context's own client (the scriptable stub) when it is not.
 *   <li>{@link EvalStandInToolProvider}: the {@code hrms} and {@code payroll} shaped tools.
 *   <li>The audit wiring the approval and action services write through, as {@code ApprovalItSupport.ItConfig} has.
 * </ul>
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({AuditIntegratorConfig.class, AuditWriter.class, CorrelationIdFilter.class})
public class AiEvalTestConfig {

    /** The Azure OpenAI endpoint, {@code https://<account>.openai.azure.com}. Unset: the stub answers. */
    public static final String ENDPOINT = "ai.eval.endpoint";

    /** The deployment name, sent as {@code model}. */
    public static final String DEPLOYMENT = "ai.eval.deployment";

    /** The token scope; the one {@code AiModelConfig} defaults to unless set. */
    public static final String TOKEN_SCOPE = "ai.eval.token-scope";

    static final String DEFAULT_SCOPE = "https://cognitiveservices.azure.com/.default";

    @Bean
    @Primary
    RecordingModelClient evalRecordingModelClient(@Qualifier("aiModelClient") AiModelClient contextClient) {
        String endpoint = System.getProperty(ENDPOINT, "");
        if (endpoint.isBlank()) {
            return new RecordingModelClient(contextClient);
        }
        String deployment = System.getProperty(DEPLOYMENT, "");
        if (deployment.isBlank()) {
            throw new IllegalStateException(ENDPOINT + " is set but " + DEPLOYMENT + " is not");
        }
        String scope = System.getProperty(TOKEN_SCOPE, "");
        return new RecordingModelClient(new AzureOpenAiModelClient(
                endpoint.strip(),
                deployment.strip(),
                new CliToken(new AzureCliCredentialBuilder().build(), scope.isBlank() ? DEFAULT_SCOPE : scope.strip()),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()));
    }

    @Bean
    EvalStandInToolProvider evalStandInToolProvider() {
        return new EvalStandInToolProvider();
    }

    /**
     * A bearer token from the Azure CLI's sign-in - on the runner, the one {@code azure/login} made with GitHub OIDC
     * - kept until five minutes before it expires. Longer to fetch than the app's managed identity, so its own wait.
     */
    static final class CliToken implements Supplier<String> {

        private static final Duration REFRESH_BEFORE_EXPIRY = Duration.ofMinutes(5);
        private static final Duration FETCH_TIMEOUT = Duration.ofSeconds(60);

        private final TokenCredential credential;
        private final TokenRequestContext context;
        private AccessToken cached;

        CliToken(TokenCredential credential, String scope) {
            this.credential = credential;
            this.context = new TokenRequestContext().addScopes(scope);
        }

        @Override
        public synchronized String get() {
            Instant now = Instant.now();
            if (cached == null
                    || cached.getExpiresAt() == null
                    || !now.isBefore(cached.getExpiresAt().toInstant().minus(REFRESH_BEFORE_EXPIRY))) {
                AccessToken fresh = credential.getToken(context).block(FETCH_TIMEOUT);
                if (fresh == null || fresh.getToken() == null) {
                    throw new IllegalStateException("The Azure CLI returned no token");
                }
                cached = fresh;
            }
            return cached.getToken();
        }
    }
}
