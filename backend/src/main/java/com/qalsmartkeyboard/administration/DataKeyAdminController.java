package com.qalsmartkeyboard.administration;

import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.qalsmartkeyboard.identity.AuthenticatedUser;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap;

/**
 * {@code getDataKeyWrapping} and {@code startDataKeyRewrap} (admin, ADR 0005 amendment 2026-12-30): where the users'
 * data keys stand per KEK version, and a manual start of the re-wrap job. Permission {@code data_keys:manage}
 * (SUPER_ADMIN). A start is audited as {@code DATA_KEY_REWRAP_START}.
 */
@RestController
class DataKeyAdminController {

	static final String WRAPPING = "/admin/v1/data-keys/wrapping";
	static final String REWRAP = "/admin/v1/data-keys/rewrap";
	static final String ENTITY = "user_data_keys";
	static final String START_ACTION = "DATA_KEY_REWRAP_START";

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record VersionDto(String keyVersion, long rows, boolean primary) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record WrappingDto(String primaryKeyVersion, Long rowsOnOtherVersions, boolean running, List<VersionDto> versions) {
	}

	private final AdminAccess admin;
	private final AuditTrail audit;
	private final DataKeyRewrap rewrap;

	DataKeyAdminController(AdminAccess admin, AuditTrail audit, DataKeyRewrap rewrap) {
		this.admin = admin;
		this.audit = audit;
		this.rewrap = rewrap;
	}

	@GetMapping(WRAPPING)
	ResponseEntity<WrappingDto> wrapping(@AuthenticationPrincipal AuthenticatedUser user) {
		admin.require(user, AdminAccess.DATA_KEYS_MANAGE, "DATA_KEY_WRAPPING_READ", ENTITY, null);
		DataKeyRewrap.Wrapping wrapping = rewrap.wrapping();
		List<VersionDto> versions = wrapping.versions().stream()
				.map(v -> new VersionDto(v.keyVersion(), v.rows(), v.primary())).toList();
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new WrappingDto(
				wrapping.primaryKeyVersion(), wrapping.rowsOnOtherVersions(), wrapping.running(), versions));
	}

	@PostMapping(REWRAP)
	ResponseEntity<Void> start(@AuthenticationPrincipal AuthenticatedUser user) {
		AdminAccess.Actor actor = admin.require(user, AdminAccess.DATA_KEYS_MANAGE, START_ACTION, ENTITY, null);
		if (rewrap.start() == DataKeyRewrap.StartOutcome.ALREADY_RUNNING) {
			throw new ApiException(ApiErrorCode.REQUEST_IN_PROGRESS);
		}
		audit.recordIndependently(new AuditTrail.Entry(actor.userId(), null, START_ACTION, ENTITY, null,
				AuditTrail.Outcome.SUCCESS, Map.of()));
		return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
	}
}
