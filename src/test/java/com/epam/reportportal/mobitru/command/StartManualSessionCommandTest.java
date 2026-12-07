/*
 * Copyright 2026 EPAM Systems
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.epam.reportportal.mobitru.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.epam.reportportal.api.model.PluginCommandRQ;
import com.epam.reportportal.base.infrastructure.persistence.entity.integration.Integration;
import com.epam.reportportal.base.infrastructure.persistence.entity.integration.IntegrationParams;
import com.epam.reportportal.base.infrastructure.rules.exception.ReportPortalException;
import com.epam.reportportal.mobitru.client.RestClientBuilder;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jasypt.util.text.BasicTextEncryptor;
import org.junit.jupiter.api.Test;

class StartManualSessionCommandTest {

  private static final BasicTextEncryptor ENCRYPTOR = createEncryptor();
  private static final String RESULT_URL =
      "https://rp.example.com/v1/public/tms/project/p/launch/1/execution/2/result?uid=1&exp=9&sig=SECRET";

  private static BasicTextEncryptor createEncryptor() {
    BasicTextEncryptor encryptor = new BasicTextEncryptor();
    encryptor.setPassword("test-secret");
    return encryptor;
  }

  private final AtomicReference<String> requestPath = new AtomicReference<>();
  private final AtomicReference<String> requestQuery = new AtomicReference<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private final AtomicReference<String> requestBody = new AtomicReference<>();
  private final AtomicInteger requestCount = new AtomicInteger();
  private final AtomicReference<String> serverBaseUrl = new AtomicReference<>();

  private HttpServer server(int status, String responseBody) throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/", exchange -> {
      requestCount.incrementAndGet();
      requestPath.set(exchange.getRequestURI().getPath());
      requestQuery.set(exchange.getRequestURI().getQuery());
      authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
      requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    serverBaseUrl.set(baseUrl(server));
    return server;
  }

  @Test
  void takesDeviceWithRpContextAndReturnsSessionUrl() throws Exception {
    HttpServer server = server(200, "{\"udid\":\"SER1\",\"deviceName\":\"Pixel\"}");
    try {
      Map<String, Object> result = command().executeCommand(integration(server, null),
          request(Map.of("serial", "SER1", "duration", 90, "rpContext", context())));

      assertEquals("/billing/unit/demo-slug/automation/api/device/SER1", requestPath.get());
      assertEquals("duration=90", requestQuery.get());
      assertEquals("Bearer token-123", authorization.get());
      assertTrue(requestBody.get().contains("\"rpContext\""));
      assertTrue(requestBody.get().contains("\"resultUrl\":\"" + RESULT_URL + "\""));
      assertTrue(requestBody.get().contains("\"executionId\":2"));
      assertEquals(baseUrl(server) + "/#!/control/SER1", result.get("sessionUrl"));
      assertEquals("Pixel", ((Map<?, ?>) result.get("capabilities")).get("deviceName"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void defaultsDurationToMaxAndUsesWorkspaceSegment() throws Exception {
    HttpServer server = server(200, "{}");
    try {
      command().executeCommand(integration(server, "ws-1"),
          request(Map.of("serial", "SER1", "rpContext", context())));

      assertEquals("/billing/unit/demo-slug/workspace/ws-1/automation/api/device/SER1",
          requestPath.get());
      assertEquals("duration=180", requestQuery.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void forwardsOnlyKnownRpContextFields() throws Exception {
    HttpServer server = server(200, "{}");
    try {
      Map<String, Object> context = new HashMap<>(context());
      context.put("evil", "do-not-forward");
      command().executeCommand(integration(server, null),
          request(Map.of("serial", "SER1", "rpContext", context)));

      assertFalse(requestBody.get().contains("evil"));
      assertFalse(requestBody.get().contains("do-not-forward"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void rejectsInvalidInputWithoutCallingMobitru() throws Exception {
    HttpServer server = server(200, "{}");
    try {
      Integration integration = integration(server, null);
      StartManualSessionCommand command = command();

      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "../etc", "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "..", "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "duration", 4294967386L, "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "duration", 90.5, "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "duration", 181, "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "duration", 0, "rpContext", context()))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1"))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "rpContext", Map.of("launchId", 1)))));
      assertThrows(ReportPortalException.class, () -> command.executeCommand(integration,
          request(Map.of("serial", "SER1", "rpContext", Map.of("resultUrl", "javascript:alert(1)")))));

      assertEquals(0, requestCount.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void integrationBaseUrlOverridesTheDefaultHost() throws Exception {
    HttpServer server = server(200, "{}");
    try {
      Integration integration = integration(server, null);
      integration.getParams().getParams().put("baseUrl", baseUrl(server) + "/");
      StartManualSessionCommand command = new StartManualSessionCommand(
          new RestClientBuilder(ENCRYPTOR), "http://unreachable.invalid", null, null, null, null);

      Map<String, Object> result = command.executeCommand(integration,
          request(Map.of("serial", "SER1", "rpContext", context())));

      assertEquals(1, requestCount.get());
      assertEquals(baseUrl(server) + "/#!/control/SER1", result.get("sessionUrl"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void mobitruErrorBecomesIntegrationErrorWithoutLeakingSignedUrl() throws Exception {
    HttpServer server = server(422, "{\"error\":\"no device\"}");
    try {
      ReportPortalException exception = assertThrows(ReportPortalException.class,
          () -> command().executeCommand(integration(server, null),
              request(Map.of("serial", "SER1", "rpContext", context()))));

      assertTrue(exception.getMessage().contains("422"));
      assertFalse(exception.getMessage().contains("SECRET"));
    } finally {
      server.stop(0);
    }
  }

  private static Map<String, Object> context() {
    Map<String, Object> context = new HashMap<>();
    context.put("projectKey", "p");
    context.put("launchId", 1);
    context.put("executionId", 2);
    context.put("expiresAt", "2026-12-01T00:00:00Z");
    context.put("resultUrl", RESULT_URL);
    context.put("steps", List.of(Map.of("id", 7, "order", 1, "instructions", "Open", "expectedResult", "Login")));
    return context;
  }

  private static PluginCommandRQ request(Map<String, Object> arguments) {
    return new PluginCommandRQ().arguments(new HashMap<>(arguments));
  }

  private StartManualSessionCommand command() {
    return new StartManualSessionCommand(new RestClientBuilder(ENCRYPTOR), serverBaseUrl.get(),
        null, null, null, null);
  }

  private static String baseUrl(HttpServer server) {
    return "http://localhost:" + server.getAddress().getPort();
  }

  private static Integration integration(HttpServer server, String workspaceId) {
    Integration integration = new Integration();
    Map<String, Object> params = new HashMap<>();
    params.put("apiKey", ENCRYPTOR.encrypt("token-123"));
    params.put("billingUnit", "demo-slug");
    if (workspaceId != null) {
      params.put("workspaceId", workspaceId);
    }
    integration.setParams(new IntegrationParams(params));
    return integration;
  }
}
