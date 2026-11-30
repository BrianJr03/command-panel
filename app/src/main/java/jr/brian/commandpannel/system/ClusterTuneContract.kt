package jr.brian.commandpannel.system

/**
 * ClusterTune's external API, version 1 (https://github.com/AurelioB/ClusterTune/wiki/API): the names and values
 * Command Panel relies on, as literals. Constants only. Within version 1, ClusterTune never renames these; it may add
 * methods, reply fields and error codes, and an unknown code counts as a failure ([ClusterTuneStatus.Failed]).
 */
object ClusterTuneContract {

    const val API_VERSION = 1

    const val PACKAGE = "com.aure.clustertune"
    const val AUTHORITY = "com.aure.clustertune.api"
    const val URI = "content://$AUTHORITY"

    // ---- methods (`ContentResolver.call` method) ----

    const val METHOD_STATE_GET = "state.get"
    const val METHOD_TUNING_GET = "tuning.get"
    const val METHOD_TUNING_SET = "tuning.set"
    const val METHOD_PROFILE_LIST = "profile.list"
    const val METHOD_PROFILE_APPLY = "profile.apply"
    const val METHOD_APP_LIST = "app.list"
    const val METHOD_APP_SET = "app.set"
    const val METHOD_APP_CLEAR = "app.clear"
    const val METHOD_DEVICE_GET = "device.get"
    const val METHOD_API_INFO = "api.info"

    /** The only methods that accept [EXTRA_IF_REVISION]; on any other method it fails with `invalid_argument`. */
    val METHODS_WITH_REVISION = setOf(METHOD_PROFILE_APPLY, METHOD_TUNING_SET)

    // ---- request extras ----

    /** Int; only 1 is accepted. */
    const val EXTRA_API_VERSION = "api_version"

    /** String; apply only if the saved tuning still has this revision, else `conflict`. */
    const val EXTRA_IF_REVISION = "if_revision"

    // ---- reply Bundle keys ----

    const val KEY_API_VERSION = "api_version"
    const val KEY_OK = "ok"
    const val KEY_CODE = "code"
    const val KEY_MESSAGE = "message"

    /** A JSON object as a string: the result, or `{}` / error details on failure. */
    const val KEY_DATA = "data"

    // ---- reply codes ----

    const val CODE_OK = "ok"
    const val CODE_ACCESS_DENIED = "access_denied"
    const val CODE_ACCESS_PENDING = "access_pending"
    const val CODE_INVALID_ARGUMENT = "invalid_argument"
    const val CODE_UNKNOWN_METHOD = "unknown_method"
    const val CODE_UNSUPPORTED_VERSION = "unsupported_version"
    const val CODE_PROFILE_NOT_FOUND = "profile_not_found"
    const val CODE_AMBIGUOUS_PROFILE = "ambiguous_profile"
    const val CODE_UNSUPPORTED = "unsupported"
    const val CODE_UNAVAILABLE = "unavailable"
    const val CODE_CONFLICT = "conflict"
    const val CODE_APPLY_FAILED = "apply_failed"
    const val CODE_SUPERSEDED = "superseded"
    const val CODE_PERSISTENCE_FAILED = "persistence_failed"
    const val CODE_OPERATION_FAILED = "operation_failed"
    const val CODE_RESPONSE_TOO_LARGE = "response_too_large"

    // ---- `unavailable` reasons (`data.reason`, and `unavailable_reason` in profile.list / device.get) ----

    const val REASON_NO_EXECUTION_METHOD = "no_execution_method"

    /** The privileged host couldn't be started or queried; retrying after a few seconds often works. */
    const val REASON_HOST_UNAVAILABLE = "host_unavailable"
    const val REASON_NO_CPU_POLICIES = "no_cpu_policies"

    // ---- profiles ----

    /** The Stock profile's id (`source` [SOURCE_VIRTUAL]). */
    const val PROFILE_STOCK = "virtual_stock"
    const val SOURCE_USER = "user"
    const val SOURCE_BUNDLED = "bundled"
    const val SOURCE_VIRTUAL = "virtual"

    // ---- change notifications (descendants of [URI]; they carry no data) ----

    const val PATH_STATE = "state"
    const val PATH_TUNING = "tuning"
    const val PATH_PROFILE = "profile"
    const val PATH_APP = "app"
}
