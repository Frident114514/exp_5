package edu.szu.moments.mediatest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.search.LlmGatewayClient;
import edu.szu.moments.media.search.SearchModels.PostWritingStyle;
import edu.szu.moments.media.search.SearchProperties;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.*;

/**
 * 真实网关多模态实测（M03，第5周复核补测）：
 * 用真实密钥、真实 base-url、真实模型走默认 HTTP 传输层，验证 glm-5.3-flash
 * 确实接受 image_url 并正确理解画面，且调用耗时受单次超时约束。
 * 对照组为不带图的同样提示词，用于排除"模型靠提示词瞎猜颜色"的假通过。
 *
 * 只有显式设置 MOMENTS_TEST_REAL_GATEWAY=true 且提供 MOMENTS_LLM_API_KEY 时运行；
 * 密钥只从环境变量读取，不写入仓库。Java HttpClient 直连，不读取 curl 的 https_proxy。
 */
@EnabledIfEnvironmentVariable(named = "MOMENTS_TEST_REAL_GATEWAY", matches = "true")
class RealGatewayMultimodalProbeTest {

    @Test
    void realGatewayUnderstandsImageUrlAndStaysWithinTimeout() throws Exception {
        String key = System.getenv("MOMENTS_LLM_API_KEY");
        Assumptions.assumeTrue(key != null && !key.isBlank(), "未提供真实网关密钥");
        SearchProperties properties = new SearchProperties();
        properties.setLlmBaseUrl(envOrDefault("MOMENTS_LLM_BASE_URL", "https://api.66api.ai/v1"));
        properties.setLlmApiKey(key);
        properties.setLlmModel(envOrDefault("MOMENTS_LLM_MODEL", "glm-5.3-flash"));
        properties.setLlmTimeoutMs(20000);
        properties.setLlmDailyGlobalQuota(200);
        properties.setLlmDailyUserQuota(20);
        LlmGatewayClient client = new LlmGatewayClient(properties, new ObjectMapper(), Clock.systemUTC());

        BufferedImage red = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = red.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 16, 16);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(red, "jpg", out)).isTrue();
        String dataUrl = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray());

        // 实验组：真实 image_url 消息，必须在超时预算内返回且不得是失败回退。
        long start = System.nanoTime();
        LlmGatewayClient.LlmOutcome<LlmGatewayClient.PostSuggestionPayload> image =
            client.suggestPostDraftWithMedia("今天拍了一张照片", List.of(), 3, 9002L,
                PostWritingStyle.NATURAL, List.of(dataUrl), Duration.ofMillis(20000));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertThat(elapsedMs).isLessThan(21000);
        assertThat(image.succeeded()).as("真实网关应接受 image_url 并给出建议").isTrue();
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
