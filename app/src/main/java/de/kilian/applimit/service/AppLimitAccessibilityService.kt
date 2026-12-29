package de.kilian.applimit.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import de.kilian.applimit.data.config.ConfigRepository
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitRuleType
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.usage.DailyLimitGrantEntity
import de.kilian.applimit.data.usage.FrictionEventEntity
import de.kilian.applimit.data.usage.RawUsageEventEntity
import de.kilian.applimit.data.usage.UsageRepository
import de.kilian.applimit.domain.DailyResetCoordinator
import de.kilian.applimit.domain.DeviceStateSnapshot
import de.kilian.applimit.domain.EnforcementEvaluator
import de.kilian.applimit.domain.EnforcementEvaluator.GrantVariant
import de.kilian.applimit.domain.UsageEngine
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Foreground detection, persistence and enforcement, serialized through one command queue. */
class AppLimitAccessibilityService : AccessibilityService() {
    private sealed interface TrackingCommand {
        data class WindowChanged(
            val timestampEpochMillis: Long,
            val window: ObservedWindow,
            val deviceState: DeviceStateSnapshot,
        ) : TrackingCommand

        data class ScreenChanged(
            val timestampEpochMillis: Long,
            val eventType: String,
            val deviceState: DeviceStateSnapshot,
        ) : TrackingCommand

        data class ConfigurationChanged(
            val snapshot: ConfigurationSnapshot,
        ) : TrackingCommand

        data class ConfirmBlock(
            val id: String,
            val variant: GrantVariant,
        ) : TrackingCommand

        data class AbortBlock(val id: String) : TrackingCommand

        data class ReevaluateHardBlock(val id: String) : TrackingCommand

        data object Tick : TrackingCommand

        data class HealthProbe(val acknowledge: () -> Unit) : TrackingCommand
    }

    private data class ObservedWindow(
        val packageName: String?,
        val className: String?,
    )

    private data class ActiveBlock(
        val id: String,
        val packageName: String,
        val evaluation: EnforcementEvaluator.Evaluation,
    ) {
        val isHardBlock: Boolean get() = evaluation.hardBlock != null
    }

    /** [blockReason] is null if the app may stay open. */
    private data class EnforcementOutcome(
        val finalizedSessions: List<UsageEngine.SessionSnapshot> = emptyList(),
        val blockReason: String? = null,
    ) {
        val rawDecisionSuffix: String get() = blockReason?.let { "|$it" }.orEmpty()
    }

    /** [correction] is null if the window list confirms the current foreground app. */
    private data class Reconciliation(
        val change: UsageEngine.Change,
        val correction: ForegroundReconciliationPolicy.Correction? = null,
    )

    private val clock: Clock = Clock.systemDefaultZone()
    private var currentZoneId: ZoneId = ZoneId.systemDefault()
    private val engine = UsageEngine(clock, currentZoneId)
    private var evaluator = EnforcementEvaluator(currentZoneId)
    private val dailyResetCoordinator = DailyResetCoordinator(clock, ZoneId::systemDefault)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commands = Channel<TrackingCommand>(capacity = Channel.UNLIMITED)

    private lateinit var repository: UsageRepository
    private lateinit var configRepository: ConfigRepository
    private lateinit var packageClassifier: ForegroundPackageClassifier
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var powerManager: PowerManager
    private lateinit var overlays: EnforcementOverlayController
    private lateinit var notifier: AppLimitNotifier

    private var currentConfiguration = ConfigurationSnapshot()
    private var targetGrants: Map<LimitTarget, EnforcementEvaluator.GrantTotals> = emptyMap()
    private val deliveredWarningKeys = mutableSetOf<String>()
    private var activeBlock: ActiveBlock? = null
    private var commandProcessor: Job? = null
    private var ticker: Job? = null
    private var tickerIntervalMillis: Long? = null
    private var hardBlockExpiryJob: Job? = null
    private var lastFlushEpochMillis = 0L

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val eventType = when (intent.action) {
                Intent.ACTION_SCREEN_ON -> "SCREEN_ON"
                Intent.ACTION_SCREEN_OFF -> "SCREEN_OFF"
                Intent.ACTION_USER_PRESENT -> "USER_PRESENT"
                else -> {
                    // The timezone changed. Every command checks the date and zone first.
                    commands.trySend(TrackingCommand.Tick)
                    return
                }
            }
            commands.trySend(
                TrackingCommand.ScreenChanged(
                    timestampEpochMillis = clock.millis(),
                    eventType = eventType,
                    deviceState = readDeviceState(),
                ),
            )
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (commandProcessor != null) return

        ForegroundAnchorService.start(this)
        WatchdogScheduler.schedulePeriodic(this)
        repository = UsageRepository(this)
        configRepository = ConfigRepository(this)
        packageClassifier = ForegroundPackageClassifier(this)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        overlays = EnforcementOverlayController(this, serviceScope)
        notifier = AppLimitNotifier(this).also { it.createChannels() }
        registerScreenReceiver()
        commandProcessor = serviceScope.launch {
            restoreState()
            serviceScope.launch {
                configRepository.observeConfiguration().collect { snapshot ->
                    commands.send(TrackingCommand.ConfigurationChanged(snapshot))
                }
            }
            updateTicker()
            deleteOldRawEvents()

            for (command in commands) {
                ensureDayContext()
                releaseExpiredHardBlock()
                when (command) {
                    is TrackingCommand.WindowChanged -> handleWindowChanged(command)
                    is TrackingCommand.ScreenChanged -> handleScreenChanged(command)
                    is TrackingCommand.ConfigurationChanged -> handleConfigurationChanged(command)
                    is TrackingCommand.ConfirmBlock ->
                        handleConfirmBlock(command.id, command.variant)
                    is TrackingCommand.AbortBlock -> handleAbortBlock(command.id)
                    is TrackingCommand.ReevaluateHardBlock -> reevaluateHardBlock(command.id)
                    TrackingCommand.Tick -> handleTick()
                    is TrackingCommand.HealthProbe -> command.acknowledge()
                }
                updateTicker()
            }
        }
        AccessibilityServiceHealthProbe.register { acknowledge ->
            commands.trySend(TrackingCommand.HealthProbe(acknowledge))
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        commands.trySend(
            TrackingCommand.WindowChanged(
                timestampEpochMillis = clock.millis(),
                window = ObservedWindow(
                    packageName = event.packageName?.toString(),
                    className = event.className?.toString(),
                ),
                deviceState = readDeviceState(),
            ),
        )
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        AccessibilityServiceHealthProbe.unregister()
        if (commandProcessor != null) {
            flushForShutdown()
            overlays.dismissAll()
            unregisterReceiver(screenReceiver)
            ForegroundAnchorService.stop(this)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    /** Best-effort final flush complements the seven-second cadence on orderly restarts. */
    private fun flushForShutdown() {
        val change = engine.tick()
        val snapshot = engine.snapshot()
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(SHUTDOWN_FLUSH_TIMEOUT_MILLIS) {
                repository.persist(snapshot, change.finalizedSessions)
            }
        }
    }

    private suspend fun restoreState() {
        val deviceState = readDeviceState()
        val today = dailyResetCoordinator.poll().date
        currentConfiguration = configRepository.getConfiguration()
        val restoredSessions = repository.restoreSessions()
        engine.synchronizeCounters(repository.restoreCounters(today))
        engine.restoreSessions(restoredSessions)
        restoreTargetGrants(today)
        val initialChange = engine.onDeviceStateChanged(deviceState)
        val resyncChange = resyncForeground(restoredSessions, deviceState)
        persist(initialChange.finalizedSessions + resyncChange.finalizedSessions)
    }

    private fun deleteOldRawEvents() {
        serviceScope.launch {
            repository.deleteRawEventsBefore(clock.millis() - RAW_EVENT_RETENTION_MILLIS)
        }
    }

    private suspend fun handleWindowChanged(command: TrackingCommand.WindowChanged) {
        val (packageName, className) = command.window
        val decision = packageClassifier.classify(packageName, className)
        val previousForeground = engine.foregroundPackage
        val wasScreenOn = engine.screenOn
        val isOverlay = decision.action == ForegroundPackageClassifier.Action.IGNORE_OVERLAY
        val reconciliation = if (isOverlay) {
            reconcileForeground(command.deviceState)
        } else {
            Reconciliation(engine.onForegroundChanged(decision.packageName, command.deviceState))
        }

        val correction = reconciliation.correction
        val keepsForeground = isOverlay && correction == null &&
            engine.foregroundPackage != null && command.deviceState.isAvailable
        val outcome = if (keepsForeground) {
            EnforcementOutcome()
        } else {
            enforceForeground(reconciliation.change, command.deviceState)
        }

        // Enforcement above intentionally precedes Room I/O to minimize any target-app flash.
        val correctionSuffix = correction
            ?.let { "|RECONCILED_${it.action}:${it.observedPackage}:${it.reason}" }
            .orEmpty()
        repository.insertRawEvent(
            RawUsageEventEntity(
                timestampEpochMillis = command.timestampEpochMillis,
                eventType = "TYPE_WINDOW_STATE_CHANGED",
                reportedPackage = packageName,
                resolvedPackage = decision.packageName,
                decision = decision.reason + correctionSuffix + outcome.rawDecisionSuffix,
                className = className,
                screenOn = command.deviceState.isAvailable,
            ),
        )
        persistIfNeeded(
            change = reconciliation.change,
            outcome = outcome,
            stateChanged = engine.foregroundPackage != previousForeground ||
                engine.screenOn != wasScreenOn,
        )
    }

    private suspend fun handleScreenChanged(command: TrackingCommand.ScreenChanged) {
        val change = engine.onDeviceStateChanged(command.deviceState)
        val outcome = enforceForeground(change, command.deviceState)
        scheduleHardBlockExpiry()
        repository.insertRawEvent(
            RawUsageEventEntity(
                timestampEpochMillis = command.timestampEpochMillis,
                eventType = command.eventType,
                reportedPackage = null,
                resolvedPackage = engine.foregroundPackage,
                decision = when {
                    !command.deviceState.isInteractive -> "DEVICE_NOT_INTERACTIVE"
                    command.deviceState.isKeyguardLocked -> "WAITING_FOR_UNLOCK"
                    else -> "DEVICE_AVAILABLE${outcome.rawDecisionSuffix}"
                },
                className = null,
                screenOn = command.deviceState.isAvailable,
            ),
        )
        persist(change.finalizedSessions + outcome.finalizedSessions)
    }

    private suspend fun handleConfigurationChanged(command: TrackingCommand.ConfigurationChanged) {
        currentConfiguration = command.snapshot
        activeBlock?.let { block ->
            if (block.isHardBlock) {
                reevaluateHardBlock(block.id)
            } else if (!evaluate(block.packageName).requiresFriction) {
                clearActiveBlock()
            }
        }
        val outcome = enforceForeground(UsageEngine.Change(), readDeviceState())
        persistIfNeeded(UsageEngine.Change(), outcome)
    }

    private suspend fun handleTick() {
        val deviceState = readDeviceState()
        val (change, correction) = reconcileForeground(deviceState)
        if (correction != null) {
            repository.insertRawEvent(
                RawUsageEventEntity(
                    timestampEpochMillis = clock.millis(),
                    eventType = "FOREGROUND_RECONCILIATION",
                    reportedPackage = correction.observedPackage,
                    resolvedPackage = correction.packageName,
                    decision = "${correction.action}:${correction.reason}",
                    className = null,
                    screenOn = deviceState.isAvailable,
                ),
            )
        }
        persistIfNeeded(change, enforceForeground(change, deviceState))
    }

    /** Warns about or blocks the app that the engine currently has in the foreground. */
    private suspend fun enforceForeground(
        usageChange: UsageEngine.Change,
        deviceState: DeviceStateSnapshot,
    ): EnforcementOutcome {
        val packageName = engine.foregroundPackage
        if (packageName == null || !deviceState.isAvailable) {
            overlays.dismissMinuteCountdown()
            return EnforcementOutcome()
        }
        activeBlock?.let { block ->
            if (block.packageName != packageName) return EnforcementOutcome()
            val finalized = rejectForeground(usageChange, deviceState)
            performGlobalAction(GLOBAL_ACTION_HOME)
            return EnforcementOutcome(finalized, "BLOCK_REASSERTED")
        }

        val evaluation = evaluate(packageName)
        if (evaluation.hardBlock != null) {
            val finalized = rejectForeground(usageChange, deviceState)
            activateHardBlock(packageName, evaluation, evaluation.hardBlock)
            logBlock(packageName, "BLOCKED_TIME_WINDOW")
            return EnforcementOutcome(finalized, "BLOCKED_TIME_WINDOW")
        }
        if (evaluation.requiresFriction) {
            val finalized = rejectForeground(usageChange, deviceState)
            activateFrictionBlock(packageName, evaluation)
            logBlock(packageName, "BLOCKED_FRICTION")
            return EnforcementOutcome(finalized, "BLOCKED_FRICTION")
        }

        deliverWarnings(evaluation)
        val countdown = evaluation.countdownSeconds
        if (countdown == null) {
            overlays.dismissMinuteCountdown()
        } else if (!overlays.showMinuteCountdown(countdown, appLabel(packageName))) {
            notifier.notifyOverlayUnavailable()
        }
        return EnforcementOutcome()
    }

    private suspend fun logBlock(packageName: String, reason: String) {
        // Null if the block screen could not be shown.
        if (activeBlock == null) return
        repository.insertRawEvent(
            RawUsageEventEntity(
                timestampEpochMillis = clock.millis(),
                eventType = RawUsageEventEntity.BLOCK_SHOWN,
                reportedPackage = packageName,
                resolvedPackage = packageName,
                decision = reason,
                className = null,
                screenOn = true,
            ),
        )
    }

    private fun evaluate(packageName: String) = evaluator.evaluate(
        now = clock.instant(),
        packageName = packageName,
        configuration = currentConfiguration,
        counters = engine.snapshot().counters,
        targetGrants = targetGrants,
    )

    private fun rejectForeground(
        usageChange: UsageEngine.Change,
        deviceState: DeviceStateSnapshot,
    ): List<UsageEngine.SessionSnapshot> {
        if (usageChange.sessionStarted) {
            engine.rejectJustStartedOpening()
            return emptyList()
        }
        return engine.onForegroundChanged(null, deviceState).finalizedSessions
    }

    private fun activateFrictionBlock(
        packageName: String,
        evaluation: EnforcementEvaluator.Evaluation,
    ) {
        val block = ActiveBlock(UUID.randomUUID().toString(), packageName, evaluation)
        val types = evaluation.breaches.map { it.type }.toSet()
        showBlock(block) {
            overlays.showFrictionBlock(
                title = "${appLabel(packageName)} hat das Tageslimit erreicht",
                reason = frictionReason(evaluation.breaches),
                confirmationLabel = { variant -> confirmationLabel(types, variant) },
                onConfirm = { variant ->
                    commands.trySend(TrackingCommand.ConfirmBlock(block.id, variant))
                },
                onAbort = { commands.trySend(TrackingCommand.AbortBlock(block.id)) },
            )
        }
    }

    private fun activateHardBlock(
        packageName: String,
        evaluation: EnforcementEvaluator.Evaluation,
        hardBlock: EnforcementEvaluator.HardBlock,
    ) {
        val block = ActiveBlock(UUID.randomUUID().toString(), packageName, evaluation)
        showBlock(block) {
            overlays.showHardBlock(
                title = "${appLabel(packageName)} ist gerade gesperrt",
                reason = hardBlockReason(hardBlock.blockedTargets),
                nextRelease = formatNextRelease(hardBlock.nextAllowedAt),
                onAbort = { commands.trySend(TrackingCommand.AbortBlock(block.id)) },
            )
        }
        scheduleHardBlockExpiry()
    }

    /** The timer stops while the phone sleeps, so it restarts on every screen event. */
    private fun scheduleHardBlockExpiry() {
        hardBlockExpiryJob?.cancel()
        val block = activeBlock ?: return
        val nextAllowedAt = block.evaluation.hardBlock?.nextAllowedAt ?: return
        hardBlockExpiryJob = serviceScope.launch {
            delay((nextAllowedAt.toEpochMilli() - clock.millis()).coerceAtLeast(250L))
            commands.send(TrackingCommand.ReevaluateHardBlock(block.id))
        }
    }

    private fun showBlock(block: ActiveBlock, showOverlay: () -> Boolean) {
        activeBlock = block
        performGlobalAction(GLOBAL_ACTION_HOME)
        val shown = showOverlay()
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (!shown) {
            activeBlock = null
            notifier.notifyOverlayUnavailable()
        }
    }

    private fun clearActiveBlock() {
        hardBlockExpiryJob?.cancel()
        overlays.dismissBlock()
        activeBlock = null
    }

    /** Covers a release time that passed while the phone slept. */
    private fun releaseExpiredHardBlock() {
        val block = activeBlock ?: return
        val nextAllowedAt = block.evaluation.hardBlock?.nextAllowedAt ?: return
        if (!nextAllowedAt.isAfter(clock.instant())) reevaluateHardBlock(block.id)
    }

    private fun reevaluateHardBlock(id: String) {
        val block = activeBlock?.takeIf { it.id == id && it.isHardBlock } ?: return
        val evaluation = evaluate(block.packageName)
        if (evaluation.hardBlock == null) {
            clearActiveBlock()
            performGlobalAction(GLOBAL_ACTION_HOME)
        } else {
            activateHardBlock(block.packageName, evaluation, evaluation.hardBlock)
        }
    }

    private suspend fun handleConfirmBlock(id: String, variant: GrantVariant) {
        val block = activeBlock?.takeIf { it.id == id && !it.isHardBlock } ?: return
        val deltas = evaluator.frictionGrantDeltas(block.evaluation.breaches, variant)
        targetGrants = evaluator.applyGrantDeltas(targetGrants, deltas)
        val date = block.evaluation.date.toString()
        repository.persistExtension(
            snapshot = engine.snapshot(),
            targetGrants = targetGrants.map { (target, grants) ->
                DailyLimitGrantEntity(
                    date = date,
                    targetType = target.storageType,
                    targetId = target.storageId,
                    grantedOpenings = grants.grantedOpenings,
                    grantedMinutes = grants.grantedMinutes,
                )
            },
            frictionEvent = frictionEvent(block, deltas),
        )
        lastFlushEpochMillis = clock.millis()
        clearActiveBlock()
        launchPackage(block.packageName)
    }

    private fun handleAbortBlock(id: String) {
        if (activeBlock?.id != id) return
        clearActiveBlock()
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun deliverWarnings(evaluation: EnforcementEvaluator.Evaluation) {
        evaluation.warnings.forEach { warning ->
            val key = "${evaluation.date}:${warning.target.storageKey}:${warning.kind}"
            if (!deliveredWarningKeys.add("$key:${warning.effectiveLimit}")) return@forEach
            val label = targetLabel(warning.target)
            when (warning.kind) {
                EnforcementEvaluator.WarningKind.MINUTES_EIGHTY_PERCENT ->
                    notifier.notifyMinuteBudgetWarning(key, label)

                EnforcementEvaluator.WarningKind.ONE_OPENING_REMAINING ->
                    notifier.notifyOpeningBudgetWarning(key, label)
            }
        }
    }

    /** Switches counters, grants and warning dedupe to a new date or timezone in one step. */
    private suspend fun ensureDayContext() {
        val transition = dailyResetCoordinator.poll()
        if (transition.zoneChanged) {
            persist(engine.updateZone(transition.zoneId).finalizedSessions)
            currentZoneId = transition.zoneId
            evaluator = EnforcementEvaluator(currentZoneId)
            activeBlock?.takeIf(ActiveBlock::isHardBlock)?.let { block ->
                commands.trySend(TrackingCommand.ReevaluateHardBlock(block.id))
            }
        }
        if (transition.dateChanged) {
            // Load first: a timezone change can lead back to a date that is already stored,
            // and the flush would overwrite its totals.
            engine.synchronizeCounters(repository.restoreCounters(transition.date))
            persist(engine.tick().finalizedSessions)
            engine.dropCountersBefore(transition.date.minusDays(1))
            restoreTargetGrants(transition.date)
            deleteOldRawEvents()
            if (activeBlock != null) {
                clearActiveBlock()
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        }
    }

    private suspend fun restoreTargetGrants(date: LocalDate) {
        targetGrants = repository.restoreTargetGrants(date)
        deliveredWarningKeys.clear()
    }

    private suspend fun persistIfNeeded(
        change: UsageEngine.Change,
        outcome: EnforcementOutcome,
        stateChanged: Boolean = false,
    ) {
        val finalizedSessions = change.finalizedSessions + outcome.finalizedSessions
        val flushDue = clock.millis() - lastFlushEpochMillis !in 0 until FLUSH_INTERVAL_MILLIS
        if (
            stateChanged || change.sessionStarted || outcome.blockReason != null ||
            finalizedSessions.isNotEmpty() || flushDue
        ) {
            persist(finalizedSessions)
        }
    }

    private suspend fun persist(finalizedSessions: List<UsageEngine.SessionSnapshot>) {
        repository.persist(engine.snapshot(), finalizedSessions)
        lastFlushEpochMillis = clock.millis()
    }

    private fun frictionEvent(
        block: ActiveBlock,
        deltas: List<EnforcementEvaluator.GrantDelta>,
    ): FrictionEventEntity {
        val target = deltas.map { it.target }.singleOrNull()
        val ruleType = block.evaluation.breaches.map { it.type }.distinct().singleOrNull()
        return FrictionEventEntity(
            id = block.id,
            date = block.evaluation.date.toString(),
            timestampEpochMillis = clock.millis(),
            triggeringPackageName = block.packageName,
            targetType = target?.storageType ?: FrictionEventEntity.MULTIPLE,
            targetId = target?.storageId
                ?: deltas.map { it.target.storageKey }.sorted().joinToString(","),
            ruleType = ruleType?.name ?: FrictionEventEntity.MULTIPLE,
            grantedOpenings = deltas.maxOf { it.grantedOpenings },
            grantedMinutes = deltas.maxOf { it.grantedMinutes },
        )
    }

    private fun appLabel(packageName: String): String = targetLabel(LimitTarget.App(packageName))

    private fun targetLabel(target: LimitTarget): String {
        val label = currentConfiguration.labelOf(target)
        return when (target) {
            is LimitTarget.App -> label ?: target.packageName
            is LimitTarget.Group -> label?.let { "Gruppe $it" } ?: "App-Gruppe"
        }
    }

    private fun frictionReason(breaches: List<EnforcementEvaluator.Breach>): String {
        val types = breaches.map { it.type }.toSet()
        val limitText = when {
            types.size > 1 -> "Zeit- und Öffnungslimit sind erreicht."
            LimitRuleType.MINUTES in types -> "Das Zeitlimit ist erreicht."
            else -> "Das Öffnungslimit ist erreicht."
        }
        val targets = breaches.map { targetLabel(it.target) }.distinct().joinToString(", ")
        return "$limitText Betroffen: $targets"
    }

    private fun confirmationLabel(types: Set<LimitRuleType>, variant: GrantVariant): String {
        val minutes = "+${variant.minutes} ${if (variant.minutes == 1) "Minute" else "Minuten"}"
        val openings = "+${variant.openings} ${if (variant.openings == 1) "Öffnung" else "Öffnungen"}"
        return listOfNotNull(
            minutes.takeIf { LimitRuleType.MINUTES in types },
            openings.takeIf { LimitRuleType.OPENINGS in types },
        ).joinToString(" und ", postfix = " freigeben")
    }

    private fun hardBlockReason(targets: Set<LimitTarget>): String {
        val labels = targets.joinToString(", ", transform = ::targetLabel)
        return "Außerhalb des erlaubten Zeitfensters für $labels. " +
            "Diese Sperre lässt sich nicht verlängern."
    }

    private fun formatNextRelease(nextAllowedAt: Instant?): String = if (nextAllowedAt == null) {
        "Keine Freigabe im konfigurierten Wochenplan"
    } else {
        val formatter = DateTimeFormatter.ofPattern("EEE, dd.MM., HH:mm 'Uhr'", Locale.GERMANY)
        "Nächste Freigabe: ${formatter.format(nextAllowedAt.atZone(currentZoneId))}"
    }

    private fun launchPackage(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
        )
        try {
            startActivity(intent)
        } catch (_: RuntimeException) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    /**
     * Reconnects tracking after a service/process restart without waiting for another window
     * transition. The active accessibility window is preferred; a previously active persisted
     * session is a short-lived fallback when the system does not expose a root window.
     */
    private fun resyncForeground(
        restoredSessions: List<UsageEngine.SessionSnapshot>,
        deviceState: DeviceStateSnapshot,
    ): UsageEngine.Change {
        if (!deviceState.isAvailable) return UsageEngine.Change()
        val lastActiveSession = restoredSessions
            .filter { it.inactiveSinceEpochMillis == null }
            .maxByOrNull { it.endedAtEpochMillis }
        val decision = listOfNotNull(
            readWindow { rootInActiveWindow },
            lastActiveSession?.let { ObservedWindow(it.packageName, className = null) },
        )
            .map { packageClassifier.classify(it.packageName, it.className) }
            .firstOrNull { it.action != ForegroundPackageClassifier.Action.IGNORE_OVERLAY }
            ?: return UsageEngine.Change()
        return engine.onForegroundChanged(decision.packageName, deviceState)
    }

    private fun readDeviceState(): DeviceStateSnapshot = DeviceStateSnapshot(
        isInteractive = powerManager.isInteractive,
        isKeyguardLocked = keyguardManager.isKeyguardLocked,
    )

    /**
     * Corrects a stale engine foreground only when the interactive-window stack provides a
     * decisive user-app or launcher window. Transient overlays alone never clear the session.
     */
    private fun reconcileForeground(deviceState: DeviceStateSnapshot): Reconciliation {
        val stateChange = engine.onDeviceStateChanged(deviceState)
        val currentPackage = engine.foregroundPackage
        if (!deviceState.isAvailable || currentPackage == null) return Reconciliation(stateChange)

        val candidates = readObservedWindows().map { observed ->
            val decision = packageClassifier.classify(observed.packageName, observed.className)
            ForegroundReconciliationPolicy.Candidate(
                packageName = observed.packageName,
                action = decision.action,
                reason = decision.reason,
            )
        }
        val correction = ForegroundReconciliationPolicy.resolve(currentPackage, candidates)
            ?: return Reconciliation(stateChange)
        val correctedChange = engine.onForegroundChanged(correction.packageName, deviceState)
        return Reconciliation(
            change = UsageEngine.Change(
                finalizedSessions =
                    stateChange.finalizedSessions + correctedChange.finalizedSessions,
                sessionStarted = correctedChange.sessionStarted,
            ),
            correction = correction,
        )
    }

    /** Reads only package/class metadata, ordered from the active top application window down. */
    private fun readObservedWindows(): List<ObservedWindow> {
        val interactiveWindows = try {
            windows
        } catch (_: RuntimeException) {
            emptyList()
        }
        return interactiveWindows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedWith(
                compareByDescending<AccessibilityWindowInfo> { it.isActive }
                    .thenByDescending { it.isFocused }
                    .thenByDescending { it.layer },
            )
            .mapNotNull { window -> readWindow { window.root } } +
            listOfNotNull(readWindow { rootInActiveWindow })
    }

    /** Another app can close its window while it is being read. */
    private fun readWindow(readRoot: () -> AccessibilityNodeInfo?): ObservedWindow? = try {
        readRoot()?.let { ObservedWindow(it.packageName?.toString(), it.className?.toString()) }
    } catch (_: RuntimeException) {
        null
    }

    private fun updateTicker() {
        val desiredInterval = TrackingCadencePolicy.intervalMillis(
            hasLiveSessions = engine.requiresTicking(),
            screenOn = engine.screenOn,
            foregroundPackage = engine.foregroundPackage,
            monitoredPackages = currentConfiguration.apps.mapTo(mutableSetOf()) { it.packageName },
        )
        if (desiredInterval == tickerIntervalMillis) return
        ticker?.cancel()
        tickerIntervalMillis = desiredInterval
        ticker = desiredInterval?.let { interval ->
            serviceScope.launch {
                while (true) {
                    delay(interval)
                    commands.send(TrackingCommand.Tick)
                }
            }
        }
    }

    private fun registerScreenReceiver() {
        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
    }

    private companion object {
        const val FLUSH_INTERVAL_MILLIS = 7_000L
        const val SHUTDOWN_FLUSH_TIMEOUT_MILLIS = 2_500L
        const val RAW_EVENT_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1_000
    }
}
