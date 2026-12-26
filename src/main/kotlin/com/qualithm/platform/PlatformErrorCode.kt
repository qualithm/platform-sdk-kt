package com.qualithm.platform

/**
 * The error codes this client version knows. The platform declares the set growable, so a code
 * added after this version decodes to [UNKNOWN], as does a failure with no response.
 *
 * @property value The code as the API sends it, such as `not_found`.
 */
public enum class PlatformErrorCode(public val value: String) {
    /** The request is malformed. */
    BAD_REQUEST("bad_request"),

    /** The token is missing, expired or revoked. */
    UNAUTHORIZED("unauthorized"),

    /** The token can't do this. */
    FORBIDDEN("forbidden"),

    /** The resource doesn't exist, or isn't visible to the token. */
    NOT_FOUND("not_found"),

    /** The request conflicts with the resource's current state. */
    CONFLICT("conflict"),

    /** A precondition on the request didn't hold. */
    PRECONDITION_FAILED("precondition_failed"),

    /** The request body's media type isn't accepted. */
    UNSUPPORTED_MEDIA_TYPE("unsupported_media_type"),

    /** The request is well formed but its contents are invalid. */
    UNPROCESSABLE_ENTITY("unprocessable_entity"),

    /** A request this one depends on failed. */
    FAILED_DEPENDENCY("failed_dependency"),

    /** Too many requests; retry later. */
    RATE_LIMITED("rate_limited"),

    /** The platform failed. */
    INTERNAL_ERROR("internal_error"),

    /** A backend the platform needs is unavailable; retry later. */
    BACKEND_UNAVAILABLE("backend_unavailable"),

    /** The change would leave the team without an owner. */
    LAST_OWNER("last_owner"),

    /** The role is higher than the caller's own. */
    ROLE_TOO_HIGH("role_too_high"),

    /** The email address is already in use. */
    EMAIL_IN_USE("email_in_use"),

    /** The one-time code is wrong or expired. */
    OTP_INVALID("otp_invalid"),

    /** The account still owns a team. */
    OWNS_TEAM("owns_team"),

    /** The account doesn't exist. */
    ACCOUNT_NOT_FOUND("account_not_found"),

    /** The account is already a member. */
    ALREADY_MEMBER("already_member"),

    /** The zone is closed. */
    ZONE_CLOSED("zone_closed"),

    /** The resource is in a different zone. */
    ZONE_MISMATCH("zone_mismatch"),

    /** The plan's limit is reached. */
    PLAN_LIMIT("plan_limit"),

    /** The registered-device limit is reached. */
    REGISTERED_LIMIT("registered_limit"),

    /** The name is already taken. */
    NAME_TAKEN("name_taken"),

    /** This needs a paid plan. */
    PAID_PLAN_REQUIRED("paid_plan_required"),

    /** The scope still holds resources. */
    SCOPE_NOT_EMPTY("scope_not_empty"),

    /** The idempotency key was reused with a different request. */
    IDEMPOTENCY_MISMATCH("idempotency_mismatch"),

    /** A request with this idempotency key is still in flight. */
    IDEMPOTENCY_IN_FLIGHT("idempotency_in_flight"),

    /** The invite's link has expired. */
    INVITE_EXPIRED("invite_expired"),

    /** The invite names another email address. */
    INVITE_EMAIL_MISMATCH("invite_email_mismatch"),

    /** The email address is from a disposable email provider. */
    EMAIL_DISPOSABLE("email_disposable"),

    /** The team is sending too many writes; retry later. */
    TEAM_WRITE_LIMITED("team_write_limited"),

    /** The team is sending too many reads; retry later. */
    TEAM_READ_LIMITED("team_read_limited"),

    /** The invoice needs a billing name and address. */
    INVOICE_BILLING_DETAILS_MISSING("invoice_billing_details_missing"),

    /** The invoice is available once its order is paid. */
    INVOICE_UNPAID("invoice_unpaid"),

    /** The path doesn't answer this HTTP method. */
    METHOD_NOT_ALLOWED("method_not_allowed"),

    /** The response can't be sent in a media type the request accepts. */
    NOT_ACCEPTABLE("not_acceptable"),

    /** The team already holds the most automations a zone allows. */
    AUTOMATION_LIMIT("automation_limit"),

    /** The team already holds the most dashboards it can. */
    DASHBOARD_LIMIT("dashboard_limit"),

    /** Only a signed-in person can do this, not a token. */
    HUMAN_REQUIRED("human_required"),

    /** The token's role doesn't allow this. */
    TOKEN_ROLE_TOO_LOW("token_role_too_low"),

    /** The scope would sit too many levels deep. */
    SCOPE_TOO_DEEP("scope_too_deep"),

    /** The team already holds the most scopes it can. */
    SCOPE_LIMIT("scope_limit"),

    /** The request body is too large. */
    PAYLOAD_TOO_LARGE("payload_too_large"),

    /** The role isn't on the team's plan. */
    ROLE_NEEDS_PLAN("role_needs_plan"),

    /** Sharing a dashboard needs a plan that includes it. */
    SHARE_NEEDS_PLAN("share_needs_plan"),

    /** Embedding a dashboard in another site needs a plan that includes it. */
    EMBED_NEEDS_PLAN("embed_needs_plan"),

    /** The share link doesn't exist or was revoked. */
    SHARE_NOT_FOUND("share_not_found"),

    /** The share link has too many open streams; retry later. */
    SHARE_STREAMS_LIMITED("share_streams_limited"),

    /** The resource's zone didn't answer in time, and a write may have applied. */
    ZONE_TIMEOUT("zone_timeout"),

    /** New authorities of this kind can't be created. */
    AUTHORITY_KIND_WITHDRAWN("authority_kind_withdrawn"),

    /** The account already holds the most API tokens it can. */
    API_TOKEN_LIMIT("api_token_limit"),

    /** The team already holds the most pending claim codes a zone allows. */
    ENROLLMENT_LIMIT("enrollment_limit"),

    /** The account already holds the most free teams it can. */
    TEAM_LIMIT("team_limit"),

    /** The team already holds the most devices its plan allows. */
    DEVICE_LIMIT("device_limit"),

    /** The API has no such route. */
    ROUTE_NOT_FOUND("route_not_found"),

    /** The request may have taken effect; check before sending it again. */
    OUTCOME_UNKNOWN("outcome_unknown"),

    /** The resource is no longer available. */
    GONE("gone"),

    /** The team already holds the most active authorities it can. */
    AUTHORITY_LIMIT("authority_limit"),

    /** Too many event streams are open; close one or retry later. */
    EVENT_STREAMS_LIMITED("event_streams_limited"),

    /** The first response to this idempotency key carried a secret, which isn't kept. */
    IDEMPOTENCY_REPLY_WITHHELD("idempotency_reply_withheld"),

    /** The team's payment details also pay for another team. */
    BILLING_SHARED("billing_shared"),

    /** The team has as many commands waiting as it can; retry once some are sent or expire. */
    DEVICE_COMMANDS_LIMITED("device_commands_limited"),

    /** A code this version doesn't know, or a failure with no response. */
    UNKNOWN("unknown");

    /** Looks up a code by its wire value. */
    public companion object {
        private val byValue = entries.filter { it != UNKNOWN }.associateBy { it.value }

        /**
         * The code for [value], or [UNKNOWN] when it's missing or this version doesn't know it.
         *
         * @param value The code as the API sent it.
         */
        public fun fromValue(value: String?): PlatformErrorCode = byValue[value] ?: UNKNOWN
    }
}
