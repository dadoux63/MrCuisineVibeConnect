package app.toque.core.machine

import app.toque.core.robot.Capabilities

/**
 * État complet et immuable de la machine, envoyé à l'interface ~10 fois par seconde.
 * [toMap]/[fromMap] servent au passage entre processus (Bundle Android).
 */
data class Snapshot(
    val link: LinkState = LinkState.OFFLINE,
    val transportName: String = "",
    val transportUp: Boolean = false,
    val faultCode: String = "",
    val faultMessage: String = "",
    val hasSample: Boolean = false,
    val sampleAgeMs: Long = -1,
    val actualTempC: Int = 0,
    val targetTempC: Int = 0,
    val rpm: Int = 0,
    val speedLevel: Int = 0,
    val weightG: Int = 0,
    val scaleStable: Boolean = false,
    val scaleState: String = "",
    val lidOpen: Boolean = false,
    val bowlDetected: Boolean = false,
    /** Couvercle « ouvert » parce que le bol est retiré (sens du capteur constaté couvercle fermé). */
    val bowlRemoved: Boolean = false,
    /** Le sens du capteur du bol a été constaté sur ce robot (couvercle fermé, donc bol en place). */
    val bowlSenseKnown: Boolean = false,
    /** Ce capteur se lit à l'envers : bit à 0 quand le bol est en place. Ne vaut que si [bowlSenseKnown]. */
    val bowlSenseInverted: Boolean = false,
    val motorOn: Boolean = false,
    val heaterOn: Boolean = false,
    val boardErrorCode: Int = 0,
    val firmware: Int = 0,
    val rxHex: String = "",
    val jobActive: Boolean = false,
    val jobKind: String = "",
    val jobLabel: String = "",
    val jobState: String = "",
    val pauseReason: String = "",
    val endReason: String = "",
    val phaseIndex: Int = 0,
    val phaseCount: Int = 0,
    val elapsedMs: Long = 0,
    val totalMs: Long = 0,
    val remainingMs: Long = 0,
    val waitingStop: Boolean = false,
    val jobSpeed: Int = 0,
    val jobTempLevel: Int = 0,
    /** Température visée de la phase en cours, en °C (40 °C et programmes du Smart compris), 0 sans chauffe. */
    val jobTempC: Int = 0,
    /** Smart : programme automatique en cours ([app.toque.core.protocol.SmartProgram]), vide sinon. */
    val jobProgram: String = "",
    val jobReverse: Boolean = false,
    val accessory: String = Accessory.BLADE.name,
    val hotBlendConfirmed: Boolean = false,
    /** Fermentation en cours (yaourt) : sa durée maximale est [Limits.MAX_MS_FERMENT], pas 99 min. */
    val jobFerment: Boolean = false,
    /**
     * Préchauffage de la vapeur en cours (Connect) : [remainingMs] reste la durée de cuisson entière,
     * qui partira à sa fin ; [preheatElapsedMs] dit depuis combien de temps il chauffe.
     */
    val preheating: Boolean = false,
    val preheatElapsedMs: Long = 0,
    val turboActive: Boolean = false,
    /** Turbo en cours : ce qu'il reste de l'appui avant son arrêt de lui-même ([Limits.MAX_MS_TURBO_PRESS]) ; 0 sinon. */
    val turboRemainingMs: Long = 0,
    val wireOperation: String = "STOP",
    val wireSpeed: Int = 0,
    val wireTempLevel: Int = 0,
    val txHex: String = "",
    val txFrames: Long = 0,
    val rxFrames: Long = 0,
    val invalidFrames: Long = 0,
    /**
     * Extinction totale : la base a coupé ses relais et ne répond peut-être plus, rien ne démarre tant que
     * l'écran du robot ne l'a pas réveillée ([MachineController.setStandby]). Les mesures datent d'avant.
     */
    val standby: Boolean = false,
) {
    val ready: Boolean get() = link == LinkState.READY && faultCode.isEmpty()
    val hasFault: Boolean get() = faultCode.isNotEmpty()
    val state: JobState? get() = if (jobState.isEmpty()) null else JobState.valueOf(jobState)
    val kind: JobKind? get() = if (jobKind.isEmpty()) null else JobKind.valueOf(jobKind)
    val running: Boolean get() = state == JobState.RUNNING || state == JobState.STARTING || state == JobState.STOPPING
    val busy: Boolean get() = running || state == JobState.PAUSED || turboActive
    val hot: Boolean get() = hasSample && actualTempC >= Limits.HOT_C

    /**
     * Température du bol telle qu'on l'affiche. Une base qui mesure par paliers (SKMC 1100 A1, firmware
     * 4924 : 0, 37, 45, 50… °C) envoie 0 sous le premier palier : « < 37 °C » plutôt qu'un « 0 °C » qui
     * ressemble à une panne (#100). Une base qui mesure en degrés n'envoie jamais 0 dans une cuisine ;
     * une base qui ne mesure pas toujours (le Smart) garde la valeur brute.
     */
    fun bowlTempText(caps: Capabilities): String {
        val first = caps.lowestTempC
        return if (actualTempC == 0 && link == LinkState.READY && caps.measuresTemperature && first != null) "< $first °C"
        else "$actualTempC °C"
    }

    fun toMap(): Map<String, Any> = linkedMapOf(
        "link" to link.name, "transportName" to transportName, "transportUp" to transportUp,
        "faultCode" to faultCode, "faultMessage" to faultMessage, "hasSample" to hasSample,
        "sampleAgeMs" to sampleAgeMs, "actualTempC" to actualTempC, "targetTempC" to targetTempC,
        "rpm" to rpm, "speedLevel" to speedLevel, "weightG" to weightG, "scaleStable" to scaleStable,
        "scaleState" to scaleState, "lidOpen" to lidOpen, "bowlDetected" to bowlDetected,
        "bowlRemoved" to bowlRemoved, "bowlSenseKnown" to bowlSenseKnown, "bowlSenseInverted" to bowlSenseInverted,
        "motorOn" to motorOn, "heaterOn" to heaterOn, "boardErrorCode" to boardErrorCode,
        "firmware" to firmware, "rxHex" to rxHex, "jobActive" to jobActive, "jobKind" to jobKind,
        "jobLabel" to jobLabel, "jobState" to jobState, "pauseReason" to pauseReason,
        "endReason" to endReason, "phaseIndex" to phaseIndex, "phaseCount" to phaseCount,
        "elapsedMs" to elapsedMs, "totalMs" to totalMs, "remainingMs" to remainingMs,
        "waitingStop" to waitingStop, "jobSpeed" to jobSpeed, "jobTempLevel" to jobTempLevel,
        "jobTempC" to jobTempC, "jobProgram" to jobProgram,
        "jobReverse" to jobReverse, "accessory" to accessory, "hotBlendConfirmed" to hotBlendConfirmed, "jobFerment" to jobFerment,
        "preheating" to preheating, "preheatElapsedMs" to preheatElapsedMs,
        "turboActive" to turboActive, "turboRemainingMs" to turboRemainingMs, "wireOperation" to wireOperation, "wireSpeed" to wireSpeed,
        "wireTempLevel" to wireTempLevel, "txHex" to txHex, "txFrames" to txFrames,
        "rxFrames" to rxFrames, "invalidFrames" to invalidFrames, "standby" to standby,
    )

    companion object {
        fun fromMap(m: Map<String, Any?>): Snapshot {
            fun s(k: String) = m[k] as? String ?: ""
            fun i(k: String) = (m[k] as? Number)?.toInt() ?: 0
            fun l(k: String) = (m[k] as? Number)?.toLong() ?: 0L
            fun b(k: String) = m[k] as? Boolean ?: false
            return Snapshot(
                link = runCatching { LinkState.valueOf(s("link")) }.getOrDefault(LinkState.OFFLINE),
                transportName = s("transportName"), transportUp = b("transportUp"),
                faultCode = s("faultCode"), faultMessage = s("faultMessage"), hasSample = b("hasSample"),
                sampleAgeMs = l("sampleAgeMs"), actualTempC = i("actualTempC"), targetTempC = i("targetTempC"),
                rpm = i("rpm"), speedLevel = i("speedLevel"), weightG = i("weightG"), scaleStable = b("scaleStable"),
                scaleState = s("scaleState"), lidOpen = b("lidOpen"), bowlDetected = b("bowlDetected"),
                bowlRemoved = b("bowlRemoved"), bowlSenseKnown = b("bowlSenseKnown"), bowlSenseInverted = b("bowlSenseInverted"),
                motorOn = b("motorOn"), heaterOn = b("heaterOn"), boardErrorCode = i("boardErrorCode"),
                firmware = i("firmware"), rxHex = s("rxHex"), jobActive = b("jobActive"), jobKind = s("jobKind"),
                jobLabel = s("jobLabel"), jobState = s("jobState"), pauseReason = s("pauseReason"),
                endReason = s("endReason"), phaseIndex = i("phaseIndex"), phaseCount = i("phaseCount"),
                elapsedMs = l("elapsedMs"), totalMs = l("totalMs"), remainingMs = l("remainingMs"),
                waitingStop = b("waitingStop"), jobSpeed = i("jobSpeed"), jobTempLevel = i("jobTempLevel"),
                jobTempC = i("jobTempC"), jobProgram = s("jobProgram"),
                jobReverse = b("jobReverse"), accessory = s("accessory").ifEmpty { Accessory.BLADE.name },
                hotBlendConfirmed = b("hotBlendConfirmed"), jobFerment = b("jobFerment"),
                preheating = b("preheating"), preheatElapsedMs = l("preheatElapsedMs"), turboActive = b("turboActive"),
                turboRemainingMs = l("turboRemainingMs"),
                wireOperation = s("wireOperation"), wireSpeed = i("wireSpeed"), wireTempLevel = i("wireTempLevel"),
                txHex = s("txHex"), txFrames = l("txFrames"), rxFrames = l("rxFrames"), invalidFrames = l("invalidFrames"),
                standby = b("standby"),
            )
        }
    }
}
