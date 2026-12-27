package com.booktown.global.config;

import org.springframework.ai.chroma.vectorstore.ChromaApi;
import org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaConnectionDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

/** ChromaDB는 요약 품질을 돕는 선택 의존성이므로, 장애가 앱 시작이나 요약 Job을 막지 않게 한다. */
@Configuration
@ConditionalOnProperty(name = "spring.ai.vectorstore.type", havingValue = "chroma", matchIfMissing = true)
public class ChromaConfig {

    private static final String VECTOR_STORE_BEAN = "vectorStore";

    /** 자동 설정된 VectorStore는 생성 시 ChromaDB에 접속한다. 처음 쓸 때 만들고, 실패하면 다음 요청에서 다시 시도한다. */
    @Bean
    static BeanFactoryPostProcessor lazyVectorStore() {
        return beanFactory -> {
            if (beanFactory.containsBeanDefinition(VECTOR_STORE_BEAN)) {
                beanFactory.getBeanDefinition(VECTOR_STORE_BEAN).setLazyInit(true);
            }
        };
    }

    @Bean
    ChromaApi chromaApi(
            ChromaConnectionDetails connectionDetails,
            JsonMapper jsonMapper,
            @Value("${booktown.chroma.read-timeout:10s}") Duration readTimeout
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(readTimeout);
        return ChromaApi.builder()
                .baseUrl(connectionDetails.getHost() + ":" + connectionDetails.getPort())
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .jsonMapper(jsonMapper)
                .build();
    }
}
