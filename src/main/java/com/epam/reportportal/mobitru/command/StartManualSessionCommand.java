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

import static com.epam.reportportal.mobitru.model.Constants.MOBITRU_BASE_URL;
import static com.epam.reportportal.mobitru.model.Constants.TAKE_DEVICE;

import com.epam.reportportal.api.model.PluginCommandRQ;
import com.epam.reportportal.base.infrastructure.persistence.dao.ProjectRepository;
import com.epam.reportportal.base.infrastructure.persistence.dao.ProjectUserRepository;
import com.epam.reportportal.base.infrastructure.persistence.dao.organization.OrganizationRepository;
import com.epam.reportportal.base.infrastructure.persistence.dao.organization.OrganizationUserRepository;
import com.epam.reportportal.base.infrastructure.persistence.entity.integration.Integration;
import com.epam.reportportal.base.infrastructure.rules.exception.ErrorType;
import com.epam.reportportal.base.infrastructure.rules.exception.ReportPortalException;
import com.epam.reportportal.extension.command.AbstractExtensionCommand;
import com.epam.reportportal.mobitru.client.RestClientBuilder;
import com.epam.reportportal.mobitru.model.IntegrationProperties;
import com.epam.reportportal.mobitru.utils.MobitruUrlBuilder;
import com.epam.reportportal.mobitru.utils.ValidationUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpStatusCodeException;

/**
 * Takes a Mobitru device for the current user and passes the ReportPortal manual test context ({@code rpContext}) to
 * Mobitru, so that the session can show the test steps and write the result back to the manual launch execution.
 *
 * <p>Arguments: {@code serial} (device serial, required), {@code rpContext} (required, must contain {@code resultUrl}),
 * {@code duration} (minutes, optional, 1-180, default 180) and {@code withAudio} (optional).
 *
 * <p>Returns {@code sessionUrl} (the page to open for the user) and {@code capabilities} (Mobitru response).
 *
 * <p>The signed URLs inside {@code rpContext} are secrets: they are never logged.
 */
@Slf4j
public class StartManualSessionCommand extends AbstractExtensionCommand<Map<String, Object>> {

  public static final String COMMAND_NAME = "startManualSession";

  static final int MAX_DURATION_MINUTES = 180;

  private static final String SERIAL = "serial";
  private static final String RP_CONTEXT = "rpContext";
  private static final String RESULT_URL = "resultUrl";
  private static final String DURATION = "duration";
  private static final String WITH_AUDIO = "withAudio";

  private static final Pattern SERIAL_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

  /**
   * Only these fields are forwarded to Mobitru; anything else the caller sent is dropped.
   */
  private static final Set<String> RP_CONTEXT_FIELDS = Set.of("projectKey", "launchId",
      "executionId", "expiresAt", RESULT_URL, "attachmentUrl", "steps");

  private final RestClientBuilder restClient;
  private final String baseUrl;

  public StartManualSessionCommand(RestClientBuilder restClient,
      ProjectRepository projectRepository, OrganizationUserRepository organizationUserRepository,
      OrganizationRepository organizationRepository, ProjectUserRepository projectUserRepository) {
    this(restClient, MOBITRU_BASE_URL, projectRepository, organizationUserRepository,
        organizationRepository, projectUserRepository);
  }

  /**
   * Visible for tests, which point the command at a local server.
   */
  StartManualSessionCommand(RestClientBuilder restClient, String baseUrl,
      ProjectRepository projectRepository, OrganizationUserRepository organizationUserRepository,
      OrganizationRepository organizationRepository, ProjectUserRepository projectUserRepository) {
    super(projectRepository, organizationUserRepository, organizationRepository,
        projectUserRepository);
    this.restClient = restClient;
    this.baseUrl = baseUrl;
  }

  @Override
  public Map<String, Object> executeCommand(Integration integration,
      PluginCommandRQ pluginCommandRq) {
    ValidationUtils.validateIntegrationParams(integration.getParams());
    Map<String, Object> arguments = pluginCommandRq.getArguments();
    if (arguments == null) {
      throw badRequest("Command arguments should be provided");
    }

    String serial = resolveSerial(arguments);
    int duration = resolveDuration(arguments);
    boolean withAudio = Boolean.parseBoolean(String.valueOf(arguments.get(WITH_AUDIO)));
    Map<String, Object> rpContext = resolveRpContext(arguments);

    IntegrationProperties properties = new IntegrationProperties(
        integration.getParams().getParams());
    String host = properties.resolveBaseUrl(baseUrl);
    String url = MobitruUrlBuilder.buildAutomationApiUrl(host, properties, TAKE_DEVICE, serial)
        + "?duration=" + duration + (withAudio ? "&withAudio=true" : "");

    try {
      Map<String, Object> capabilities = restClient.getRestClient()
          .post()
          .uri(url)
          .header(HttpHeaders.AUTHORIZATION, restClient.bearerAuthHeader(properties))
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of(RP_CONTEXT, rpContext))
          .retrieve()
          .body(new ParameterizedTypeReference<>() {
          });

      Map<String, Object> result = new LinkedHashMap<>();
      result.put("sessionUrl", host + "/#!/control/" + serial);
      result.put("capabilities", capabilities == null ? Map.of() : capabilities);
      return result;
    } catch (HttpStatusCodeException e) {
      // do not log the request: rpContext carries signed URLs
      log.error("Mobitru rejected the request to take device '{}': HTTP {}", serial,
          e.getStatusCode().value());
      throw new ReportPortalException(ErrorType.UNABLE_INTERACT_WITH_INTEGRATION,
          "Mobitru could not start the session (HTTP " + e.getStatusCode().value() + ").");
    } catch (Exception e) {
      log.error("Failed to start Mobitru session for device '{}'", serial, e);
      throw new ReportPortalException(ErrorType.UNABLE_INTERACT_WITH_INTEGRATION,
          "Failed to start the Mobitru session.");
    }
  }

  @Override
  public String getName() {
    return COMMAND_NAME;
  }

  private static String resolveSerial(Map<String, Object> arguments) {
    Object raw = arguments.get(SERIAL);
    if (raw == null || !SERIAL_PATTERN.matcher(raw.toString()).matches()) {
      throw badRequest(SERIAL + " should be provided, start with a letter or digit and contain only letters, digits and . _ : -");
    }
    return raw.toString();
  }

  private static int resolveDuration(Map<String, Object> arguments) {
    Object raw = arguments.get(DURATION);
    if (raw == null) {
      return MAX_DURATION_MINUTES;
    }
    long duration;
    try {
      if (raw instanceof Number number) {
        if (number.doubleValue() != Math.rint(number.doubleValue())) {
          throw badRequest(DURATION + " should be a whole number of minutes");
        }
        duration = number.longValue();
      } else {
        duration = Long.parseLong(raw.toString().trim());
      }
    } catch (NumberFormatException e) {
      throw badRequest(DURATION + " should be a number of minutes");
    }
    if (duration < 1 || duration > MAX_DURATION_MINUTES) {
      throw badRequest(DURATION + " should be between 1 and " + MAX_DURATION_MINUTES);
    }
    return (int) duration;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> resolveRpContext(Map<String, Object> arguments) {
    if (!(arguments.get(RP_CONTEXT) instanceof Map<?, ?> raw)) {
      throw badRequest(RP_CONTEXT + " should be provided");
    }
    Map<String, Object> context = new LinkedHashMap<>();
    ((Map<String, Object>) raw).forEach((key, value) -> {
      if (RP_CONTEXT_FIELDS.contains(key) && value != null) {
        context.put(key, value);
      }
    });
    Object resultUrl = context.get(RESULT_URL);
    if (!(resultUrl instanceof String url) || !ValidationUtils.isHttpUrl(url)) {
      throw badRequest(RP_CONTEXT + "." + RESULT_URL + " should be an http(s) URL");
    }
    return context;
  }

  private static ReportPortalException badRequest(String message) {
    return new ReportPortalException(ErrorType.BAD_REQUEST_ERROR, message);
  }
}
