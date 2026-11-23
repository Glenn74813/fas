/**
 * Cross-cutting building blocks used by every module: the error model, request/actor context,
 * business clock and effective-dating helpers. This module must not depend on any business module.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Shared kernel", type = org.springframework.modulith.ApplicationModule.Type.OPEN)
package ph.gov.pcso.fas.shared;
