package com.shiparrival.adapter.maersk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shiparrival.adapter.TrackingResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.PageLoadStrategy;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "maersk.probe", matches = "true")
class MaerskLiveProbeTest {

    private static final String DEFAULT_TRACKING_NUMBER = "279554993";
    private static final Duration PAGE_LOAD_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(45);
    private static final long POLL_INTERVAL_MS = 500L;

    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/132.0.0.0 Safari/537.36";

    private static final String ANTI_DETECTION_SCRIPT =
            "Object.defineProperty(navigator, 'webdriver', {get: () => undefined});";

    private static final String PROBE_FETCH_INTERCEPTOR = """
            (function () {
                if (window.__probeInterceptorInstalled) {
                    return;
                }
                window.__probeInterceptorInstalled = true;
                window.__maerskTrackingResponses = [];
                window.__allFetchResponses = [];
                const originalFetch = window.fetch;
                window.fetch = async function (...args) {
                    const url = typeof args[0] === 'string'
                        ? args[0]
                        : (args[0] && args[0].url) || '';
                    try {
                        const response = await originalFetch.apply(this, args);
                        try {
                            const clone = response.clone();
                            clone.text().then(text => {
                                const record = {
                                    url: url,
                                    status: response.status,
                                    statusText: response.statusText,
                                    body: text
                                };
                                window.__allFetchResponses.push(record);
                                if (url.indexOf('/synergy/tracking/') !== -1) {
                                    window.__maerskTrackingResponses.push({
                                        status: response.status,
                                        body: text
                                    });
                                }
                            }).catch(err => {
                                window.__allFetchResponses.push({
                                    url: url,
                                    status: response.status,
                                    error: err.toString()
                                });
                            });
                        } catch (e) {
                            // clone failed
                        }
                        return response;
                    } catch (fetchErr) {
                        window.__allFetchResponses.push({
                            url: url,
                            error: fetchErr.toString()
                        });
                        throw fetchErr;
                    }
                };
            })();
            """;

    @Test
    @DisplayName("Sonda en vivo para la guía Maersk")
    void probeMaerskTracking() {
        String guide = System.getProperty("maersk.guide");
        if (guide == null || guide.isBlank()) {
            guide = DEFAULT_TRACKING_NUMBER;
        } else {
            guide = guide.trim();
        }
        String trackingUrl = "https://www.maersk.com/tracking/" + guide;

        String proxy = System.getProperty("maersk.proxy", System.getenv("MAERSK_PROXY"));

        System.out.println("================================================================================");
        System.out.println(">>> INICIANDO SONDA EN VIVO MAERSK PARA GUIA: " + guide);
        System.out.println(">>> URL OBJETIVO: " + trackingUrl);
        if (proxy != null && !proxy.isBlank()) {
            System.out.println(">>> PROXY CONFIGURADO: " + proxy.trim());
        } else {
            System.out.println(">>> CONEXION DIRECTA (sin proxy)");
        }
        System.out.println("================================================================================");

        ChromeOptions options = new ChromeOptions();
        options.addArguments(
                "--headless=new",
                "--disable-gpu",
                "--no-sandbox",
                "--disable-dev-shm-usage",
                "--window-size=1920,1080",
                "--disable-blink-features=AutomationControlled",
                "--blink-settings=imagesEnabled=false",
                "--lang=en-US,en;q=0.9",
                "--user-agent=" + USER_AGENT
        );
        if (proxy != null && !proxy.isBlank()) {
            options.addArguments("--proxy-server=" + proxy.trim());
        }
        options.setPageLoadStrategy(PageLoadStrategy.EAGER);
        options.setExperimentalOption("excludeSwitches", List.of("enable-automation"));
        options.setExperimentalOption("useAutomationExtension", false);
        options.setExperimentalOption("prefs", Map.of(
                "profile.managed_default_content_settings.images", 2
        ));

        ChromeDriver driver = null;
        try {
            driver = new ChromeDriver(options);
            driver.manage().timeouts().pageLoadTimeout(PAGE_LOAD_TIMEOUT);
            driver.executeCdpCommand(
                    "Network.setUserAgentOverride",
                    SeleniumMaerskTrackingClient.createUserAgentOverrideParams());
            driver.executeCdpCommand(
                    "Page.addScriptToEvaluateOnNewDocument",
                    Map.of("source", SeleniumMaerskTrackingClient.ANTI_DETECTION_SCRIPT));
            driver.executeCdpCommand(
                    "Page.addScriptToEvaluateOnNewDocument",
                    Map.of("source", PROBE_FETCH_INTERCEPTOR));

            System.out.println(">>> Navegador inicializado con CDP scripts. Cargando URL...");
            driver.get(trackingUrl);

            long deadline = System.currentTimeMillis() + RESPONSE_TIMEOUT.toMillis();
            List<?> trackingResponses = null;
            List<?> allResponses = null;

            while (System.currentTimeMillis() < deadline) {
                try {
                    Object rawTracking = ((JavascriptExecutor) driver).executeScript(
                            "return window.__maerskTrackingResponses || [];");
                    Object rawAll = ((JavascriptExecutor) driver).executeScript(
                            "return window.__allFetchResponses || [];");

                    if (rawTracking instanceof List<?> list && !list.isEmpty()) {
                        trackingResponses = list;
                        allResponses = (List<?>) rawAll;
                        System.out.println(">>> Respuesta de tracking detectada en window.__maerskTrackingResponses!");
                        break;
                    }
                    if (rawAll instanceof List<?> list) {
                        allResponses = list;
                    }
                } catch (WebDriverException ex) {
                    System.out.println(">>> Error evaluando JS en driver: " + ex.getMessage());
                }

                try {
                    Thread.sleep(POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            System.out.println("================================================================================");
            System.out.println(">>> ESTADO FINAL DE LA PAGINA:");
            System.out.println("URL actual: " + driver.getCurrentUrl());
            System.out.println("Título: " + driver.getTitle());
            System.out.println("================================================================================");

            // Inspeccionar texto visible de la página
            try {
                String bodyText = driver.findElement(By.tagName("body")).getText();
                System.out.println(">>> TEXTO VISIBLE DEL BODY (primeros 2000 chars):");
                System.out.println(bodyText.substring(0, Math.min(bodyText.length(), 2000)));
                System.out.println("--------------------------------------------------------------------------------");
            } catch (Exception ex) {
                System.out.println(">>> No se pudo obtener el texto del body: " + ex.getMessage());
            }

            // Inspeccionar todas las llamadas Fetch
            if (allResponses != null && !allResponses.isEmpty()) {
                System.out.println(">>> TODAS LAS LLAMADAS FETCH CAPTURADAS (" + allResponses.size() + "):");
                for (int i = 0; i < allResponses.size(); i++) {
                    Object item = allResponses.get(i);
                    if (item instanceof Map<?, ?> map) {
                        System.out.println("  [" + i + "] URL: " + map.get("url"));
                        System.out.println("      Status: " + map.get("status") + " " + map.get("statusText"));
                        Object body = map.get("body");
                        if (body != null) {
                            String bStr = body.toString();
                            System.out.println("      Body (" + bStr.length() + " chars): "
                                    + bStr.substring(0, Math.min(bStr.length(), 500)));
                        }
                        if (map.get("error") != null) {
                            System.out.println("      Error: " + map.get("error"));
                        }
                    }
                }
            } else {
                System.out.println(">>> No se capturaron llamadas fetch en window.__allFetchResponses");
            }

            // Inspeccionar específicamente window.__maerskTrackingResponses
            String capturedJson = null;
            if (trackingResponses != null && !trackingResponses.isEmpty()) {
                System.out.println("================================================================================");
                System.out.println(">>> RESPUESTAS EN window.__maerskTrackingResponses (" + trackingResponses.size() + "):");
                for (int i = 0; i < trackingResponses.size(); i++) {
                    Object item = trackingResponses.get(i);
                    if (item instanceof Map<?, ?> map) {
                        Object status = map.get("status");
                        Object body = map.get("body");
                        System.out.println("  Respuesta #" + i + " - HTTP Status: " + status);
                        if (body != null) {
                            String bodyStr = body.toString();
                            System.out.println("  Body length: " + bodyStr.length());
                            System.out.println("  Body preview (hasta 2000 chars):");
                            System.out.println(bodyStr.substring(0, Math.min(bodyStr.length(), 2000)));
                            if (bodyStr.trim().startsWith("{") && capturedJson == null) {
                                capturedJson = bodyStr;
                            }
                        }
                    }
                }
            } else {
                System.out.println(">>> NO SE CAPTURO NINGUNA RESPUESTA EN window.__maerskTrackingResponses");
                // Ver si hay HTML de bloqueo
                String pageSource = driver.getPageSource();
                System.out.println(">>> Page source preview (1000 chars):");
                System.out.println(pageSource.substring(0, Math.min(pageSource.length(), 1000)));
            }

            System.out.println("================================================================================");
            System.out.println(">>> EVALUACION CON MaerskTrackingAdapter:");
            if (capturedJson != null) {
                System.out.println(">>> Pasando JSON capturado a MaerskTrackingAdapter...");
                final String finalJson = capturedJson;
                MaerskTrackingClient mockClient = new MaerskTrackingClient() {
                    @Override
                    public String fetchTrackingJson(String trackingNumber) {
                        return finalJson;
                    }

                    @Override
                    public void close() {
                    }
                };
                MaerskTrackingAdapter adapter = new MaerskTrackingAdapter(mockClient, new ObjectMapper());
                TrackingResult result = adapter.track(guide);
                System.out.println(">>> TrackingResult.isSuccess(): " + result.isSuccess());
                System.out.println(">>> TrackingResult.getErrorMessage(): " + result.getErrorMessage());
                System.out.println(">>> TrackingResult.getDetectedStatus(): " + result.getDetectedStatus());
                System.out.println(">>> TrackingResult.getTrackingNumber(): " + result.getTrackingNumber());
                System.out.println(">>> TrackingResult.getContainerNumber(): " + result.getContainerNumber());
                System.out.println(">>> TrackingResult.getVesselName(): " + result.getVesselName());
                System.out.println(">>> TrackingResult.getVoyageNumber(): " + result.getVoyageNumber());
                System.out.println(">>> TrackingResult.getPortOfLoading(): " + result.getPortOfLoading());
                System.out.println(">>> TrackingResult.getPortOfDischarge(): " + result.getPortOfDischarge());
                System.out.println(">>> TrackingResult.getDepartureDate(): " + result.getDepartureDate());
                System.out.println(">>> TrackingResult.getEstimatedArrival(): " + result.getEstimatedArrival());
                System.out.println(">>> TrackingResult.getActualArrival(): " + result.getActualArrival());
                System.out.println(">>> TrackingResult.getRawStatusMessage(): " + result.getRawStatusMessage());
            } else {
                System.out.println(">>> No se pudo obtener JSON para evaluar con MaerskTrackingAdapter.");
            }
            System.out.println("================================================================================");

        } finally {
            if (driver != null) {
                driver.quit();
            }
        }
    }
}
