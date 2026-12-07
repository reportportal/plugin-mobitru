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

package com.epam.reportportal.mobitru.model;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.epam.reportportal.base.infrastructure.persistence.entity.integration.IntegrationParams;
import com.epam.reportportal.base.infrastructure.rules.exception.ReportPortalException;
import com.epam.reportportal.mobitru.utils.ValidationUtils;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class IntegrationPropertiesTest {

  @Test
  void usesProductionHostWhenBaseUrlIsNotConfigured() {
    assertEquals("https://app.mobitru.com", properties(null).resolveBaseUrl());
    assertEquals("https://app.mobitru.com", properties("  ").resolveBaseUrl());
    assertEquals("https://app.mobitru.com", new IntegrationProperties(baseParams()).resolveBaseUrl());
  }

  @Test
  void usesCustomDefaultWhenBaseUrlIsNotConfigured() {
    assertEquals("http://localhost:1", properties(null).resolveBaseUrl("http://localhost:1"));
  }

  @Test
  void configuredBaseUrlWinsAndLosesTrailingSlashes() {
    assertEquals("https://dev.mobitru.example",
        properties("https://dev.mobitru.example//").resolveBaseUrl());
    assertEquals("https://dev.mobitru.example/mobitru",
        properties(" https://dev.mobitru.example/mobitru/ ").resolveBaseUrl("http://localhost:1"));
  }

  @Test
  void nonStringBaseUrlIsIgnored() {
    assertEquals("https://app.mobitru.com", properties(42).resolveBaseUrl());
  }

  @Test
  void acceptsMissingBlankAndValidBaseUrl() {
    assertDoesNotThrow(() -> validate(null));
    assertDoesNotThrow(() -> validate(""));
    assertDoesNotThrow(() -> validate("https://dev.mobitru.example"));
    assertDoesNotThrow(() -> validate("http://10.0.0.5:8080/mobitru/"));
  }

  @Test
  void rejectsInvalidBaseUrl() {
    for (Object bad : new Object[] {"ftp://example.com", "mobitru.example", "https://",
        "https://user:pw@host.example", "https://host.example/?a=b", "https://host.example/#x",
        "javascript:alert(1)", 42}) {
      assertThrows(ReportPortalException.class, () -> validate(bad), String.valueOf(bad));
    }
  }

  private static void validate(Object baseUrl) {
    Map<String, Object> params = baseParams();
    params.put("baseUrl", baseUrl);
    ValidationUtils.validateIntegrationParams(new IntegrationParams(params));
  }

  private static Map<String, Object> baseParams() {
    Map<String, Object> params = new HashMap<>();
    params.put("apiKey", "k");
    params.put("billingUnit", "b");
    return params;
  }

  private static IntegrationProperties properties(Object baseUrl) {
    Map<String, Object> params = baseParams();
    params.put("baseUrl", baseUrl);
    return new IntegrationProperties(params);
  }
}
