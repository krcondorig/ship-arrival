package com.shiparrival.adapter.maersk;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.PageLoadStrategy;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SeleniumMaerskTrackingClientTest {

    @Test
    @DisplayName("Debe usar carga EAGER para no esperar recursos secundarios de Maersk")
    void shouldUseEagerPageLoadStrategy() {
        ChromeOptions options = SeleniumMaerskTrackingClient.createChromeOptions();

        assertThat(options.asMap()).containsKey("pageLoadStrategy");
        assertThat(options.asMap().get("pageLoadStrategy")).isEqualTo(PageLoadStrategy.EAGER);
    }

    @Test
    @DisplayName("Debe bloquear descarga de imágenes para reducir consumo de red y acelerar consultas")
    void shouldDisableImagesLoading() {
        ChromeOptions options = SeleniumMaerskTrackingClient.createChromeOptions();

        @SuppressWarnings("unchecked")
        Map<String, Object> chromeOptions = (Map<String, Object>) options.asMap().get("goog:chromeOptions");
        assertThat(chromeOptions).isNotNull();

        @SuppressWarnings("unchecked")
        List<String> args = (List<String>) chromeOptions.get("args");
        assertThat(args).contains("--blink-settings=imagesEnabled=false");

        @SuppressWarnings("unchecked")
        Map<String, Object> prefs = (Map<String, Object>) chromeOptions.get("prefs");
        assertThat(prefs).isNotNull();
        assertThat(prefs).containsEntry("profile.managed_default_content_settings.images", 2);
    }

    @Test
    @DisplayName("Debe configurar parámetros de Network.setUserAgentOverride con Client Hints de Windows")
    void shouldConfigureUserAgentOverrideParametersWithClientHints() {
        Map<String, Object> params = SeleniumMaerskTrackingClient.createUserAgentOverrideParams();

        assertThat(params).containsEntry("userAgent", SeleniumMaerskTrackingClient.USER_AGENT);
        assertThat(params).containsEntry("acceptLanguage", "en-US,en;q=0.9");
        assertThat(params).containsEntry("platform", "Win32");

        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) params.get("userAgentMetadata");
        assertThat(metadata).isNotNull();
        assertThat(metadata).containsEntry("platform", "Windows");
        assertThat(metadata).containsEntry("platformVersion", "10.0.0");
        assertThat(metadata).containsEntry("architecture", "x86");
        assertThat(metadata).containsEntry("model", "");
        assertThat(metadata).containsEntry("mobile", false);
        assertThat(metadata).containsEntry("bitness", "64");
        assertThat(metadata).containsEntry("wow64", false);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> brands = (List<Map<String, Object>>) metadata.get("brands");
        assertThat(brands).isNotEmpty();
        assertThat(brands).anyMatch(b -> "Google Chrome".equals(b.get("brand")) && "132".equals(b.get("version")));
        assertThat(brands).anyMatch(b -> "Chromium".equals(b.get("brand")) && "132".equals(b.get("version")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fullVersionList = (List<Map<String, Object>>) metadata.get("fullVersionList");
        assertThat(fullVersionList).isNotEmpty();
        assertThat(fullVersionList).anyMatch(b -> "Google Chrome".equals(b.get("brand")) && "132.0.0.0".equals(b.get("version")));
        assertThat(fullVersionList).anyMatch(b -> "Chromium".equals(b.get("brand")) && "132.0.0.0".equals(b.get("version")));
    }

    @Test
    @DisplayName("Debe incluir script anti-detección reforzado para evadir Akamai Bot Manager")
    void shouldIncludeReinforcedAntiDetectionScript() {
        String script = SeleniumMaerskTrackingClient.ANTI_DETECTION_SCRIPT;

        assertThat(script).contains("delete Object.getPrototypeOf(navigator).webdriver");
        assertThat(script).contains("Object.defineProperty(navigator, 'webdriver'");
        assertThat(script).contains("Object.defineProperty(navigator, 'platform'");
        assertThat(script).contains("'Win32'");
        assertThat(script).contains("Object.defineProperty(navigator, 'languages'");
        assertThat(script).contains("'en-US', 'en'");
        assertThat(script).contains("window.chrome = { runtime: {} }");
    }

    @Test
    @DisplayName("Debe configurar comandos CDP en el driver incluyendo setUserAgentOverride e interceptor")
    void shouldConfigureCdpOnDriver() {
        ChromeDriver driver = mock(ChromeDriver.class);
        SeleniumMaerskTrackingClient client = new SeleniumMaerskTrackingClient();

        client.configureCdp(driver);

        verify(driver).executeCdpCommand(
                "Network.setUserAgentOverride",
                SeleniumMaerskTrackingClient.createUserAgentOverrideParams());
        verify(driver).executeCdpCommand(
                "Page.addScriptToEvaluateOnNewDocument",
                Map.of("source", SeleniumMaerskTrackingClient.ANTI_DETECTION_SCRIPT));
        verify(driver).executeCdpCommand(
                "Page.addScriptToEvaluateOnNewDocument",
                Map.of("source", SeleniumMaerskTrackingClient.FETCH_INTERCEPTOR));
    }
}
