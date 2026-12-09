package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.ai.AiBudget
import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.GenerationRequest
import com.voluene.monobrowser.ai.OnDeviceModel
import com.voluene.monobrowser.ai.OnDeviceModelException
import com.voluene.monobrowser.ai.generateText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * The agent loop: asks the model for one action, parses it, runs the tool (after the user's confirmation when it changes
 * something), shows the model what came back, until the model answers, the step limit is reached, or the run fails.
 * Pure coroutines over [OnDeviceModel] and [AgentEnv], no Android: tested with a scripted model. Cancel by cancelling the
 * coroutine (nothing runs after that, a pending question to the user is dropped).
 *
 * Safety, in one place: web content is only ever shown to the model as `<data>`; a tool that changes state returns a
 * [Plan.Change] and [ConfirmPolicy] decides whether the user is asked, so the model cannot skip the question; unknown
 * tools and bad arguments never reach the browser.
 */
class AgentRunner(
    private val model: OnDeviceModel,
    private val env: AgentEnv,
    private val language: String,
    /** Asks the user; false = declined (also when nobody answered). */
    private val confirm: suspend (ConfirmRequest) -> Boolean,
    private val limits: AgentLimits = AgentLimits(),
    private val tools: List<AgentTool> = AgentTools.all,
    private val onStep: (AgentStep) -> Unit = {},
    /** Called with the number of the step the model is being asked for. */
    private val onThinking: (Int) -> Unit = {},
) {
    private class Gen(val text: String?, val failure: AgentFailure? = null, val ai: AiFailure? = null)

    suspend fun run(rawTask: String): AgentOutcome {
        val task = AgentPrompts.cleanTask(rawTask)
        val turns = ArrayList<AgentTurn>()
        val steps = ArrayList<AgentStep>()
        val ctx = ToolContext(env, task)
        var tainted = false
        var bad = 0
        var lastCall: String? = null
        var repeats = 0

        fun record(index: Int, tool: String, args: JsonObject?, note: String?, result: String, status: StepStatus, untrusted: Boolean) {
            val argText = args?.takeIf { it.isNotEmpty() }?.toString().orEmpty()
            turns += AgentTurn(index, tool, argText, note, result, untrusted)
            val step = AgentStep(index, tool, argText.take(300), result.take(AgentLimits.LOG_RESULT_CHARS), status, untrusted)
            steps += step
            onStep(step)
        }

        for (n in 1..limits.maxSteps) {
            onThinking(n)
            val gen = generate { budget -> AgentPrompts.build(task, language, env.details.keys, tools, turns, budget) }
            if (gen.failure != null) return AgentOutcome.Failed(gen.failure, steps, gen.ai)
            val raw = gen.text.orEmpty()
            when (val parsed = AgentParser.parse(raw)) {
                is ParsedAction.Invalid -> {
                    if (++bad >= limits.maxBadOutputs) return badOutput(steps, raw)
                    record(n, "?", null, null, "That was not a valid action (${parsed.reason}). Reply with one JSON object like {\"tool\":\"list_tabs\"}.", StepStatus.INVALID, false)
                }
                is ParsedAction.Call -> {
                    if (parsed.tool in AgentTools.ANSWER_ALIASES) {
                        val answer = answerOf(parsed.args)
                        if (answer != null) return AgentOutcome.Answered(answer, steps)
                        if (++bad >= limits.maxBadOutputs) return badOutput(steps, raw)
                        record(n, AgentTools.ANSWER, null, null, "The answer needs \"text\".", StepStatus.INVALID, false)
                        continue
                    }
                    val tool = tools.firstOrNull { it.name == parsed.tool }
                    if (tool == null) {
                        if (++bad >= limits.maxBadOutputs) return badOutput(steps, raw)
                        record(n, parsed.tool.take(40), null, null, "Unknown tool. Use one of: ${AgentTools.names.joinToString()}.", StepStatus.INVALID, false)
                        continue
                    }
                    bad = 0
                    val key = parsed.tool + parsed.args.toString()
                    if (key == lastCall) repeats++ else repeats = 0
                    lastCall = key
                    if (repeats >= 2) {
                        // The same call three times in a row: it is going in circles.
                        record(n, tool.name, parsed.args, parsed.note, "Repeated call. Answer now with what you know.", StepStatus.INVALID, false)
                        break
                    }
                    val outcome = execute(tool, parsed.args, ctx, tainted)
                    if (outcome.untrusted) tainted = true
                    record(n, tool.name, parsed.args, parsed.note, outcome.text, outcome.status, outcome.untrusted)
                }
            }
        }
        return finish(task, turns, steps)
    }

    /** What running one tool call came to. */
    private class Executed(val text: String, val status: StepStatus, val untrusted: Boolean)

    private suspend fun execute(tool: AgentTool, args: JsonObject, ctx: ToolContext, tainted: Boolean): Executed {
        val plan = try {
            withTimeoutOrNull(limits.toolTimeoutMs) { tool.plan(args, ctx) }
                ?: return Executed("The tool took too long.", StepStatus.ERROR, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return Executed("The tool failed.", StepStatus.ERROR, false)
        }
        val action = when (plan) {
            is Plan.Invalid -> return Executed(plan.message, StepStatus.INVALID, false)
            is Plan.Run -> plan.run
            is Plan.Change -> {
                if (ConfirmPolicy.required(plan, tainted)) {
                    val accepted = withTimeoutOrNull(limits.confirmTimeoutMs) { confirm(plan.request.withWebContent(tainted)) } ?: false
                    if (!accepted) return Executed("The user declined this action. Do not try it again: continue without it or answer.", StepStatus.DECLINED, false)
                }
                plan.run
            }
        }
        return try {
            val result = withTimeoutOrNull(limits.toolTimeoutMs) { action() } ?: return Executed("The tool took too long.", StepStatus.ERROR, false)
            Executed(result.text, if (result.ok) StepStatus.OK else StepStatus.ERROR, result.untrusted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Executed("The tool failed.", StepStatus.ERROR, false)
        }
    }

    /** The step limit (or a loop) ended the run: one more request, with tools off, for an answer from what is known. */
    private suspend fun finish(task: String, turns: List<AgentTurn>, steps: List<AgentStep>): AgentOutcome {
        val gen = generate { budget -> AgentPrompts.build(task, language, env.details.keys, tools, turns, budget, finalOnly = true) }
        if (gen.failure != null) return AgentOutcome.Failed(gen.failure, steps, gen.ai)
        val raw = gen.text.orEmpty()
        val parsed = AgentParser.parse(raw)
        if (parsed is ParsedAction.Call && parsed.tool in AgentTools.ANSWER_ALIASES) {
            answerOf(parsed.args)?.let { return AgentOutcome.Answered(it, steps, forced = true) }
        }
        return AgentOutcome.Failed(AgentFailure.STEP_LIMIT, steps, partialText = freeText(raw))
    }

    private fun badOutput(steps: List<AgentStep>, raw: String) = AgentOutcome.Failed(AgentFailure.BAD_OUTPUT, steps, partialText = freeText(raw))

    /** The model's reply when it is plain text (no JSON at all): shown to the user as an unchecked answer. */
    private fun freeText(raw: String): String? =
        raw.trim().takeIf { it.length >= 20 && '{' !in it }?.take(AgentLimits.MAX_ANSWER_CHARS)

    private fun answerOf(args: JsonObject): AgentAnswer? {
        val text = args.str("text", "answer", "result", "message", "summary", "response").orEmpty().trim().take(AgentLimits.MAX_ANSWER_CHARS)
        val table = AnswerTable.parse(args["table"] ?: args["data"])
        if (text.isEmpty() && table == null) return null
        return AgentAnswer(text, table)
    }

    /** One model request, with the usual answers to the model's failures: waits when busy, asks for less when the input was too large. */
    private suspend fun generate(buildPrompt: (budgetChars: Int) -> String): Gen {
        var scale = 1f
        var shrinks = 0
        var busyWaits = 0
        while (true) {
            val limit = runCatching { model.tokenLimit() }.getOrNull()
            val budget = AiBudget.pageChars(limit, limits.maxOutputTokens, 0, scale)
            val request = GenerationRequest(
                AiTask.GENERIC, buildPrompt(budget), language, maxOutputTokens = limits.maxOutputTokens, temperature = 0.1f,
            )
            try {
                val text = withTimeoutOrNull(limits.stepTimeoutMs) { model.generateText(request) }
                    ?: return Gen(null, AgentFailure.TIMEOUT)
                return Gen(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OnDeviceModelException) {
                when {
                    e.failure == AiFailure.TOO_LARGE && shrinks < MAX_SHRINKS -> { shrinks++; scale *= SHRINK }
                    e.failure == AiFailure.BUSY && busyWaits < MAX_BUSY_WAITS -> delay(maxOf(e.retryAfterMs, BUSY_BASE_MS shl busyWaits++))
                    // An empty reply is a bad action like any other (the loop counts it).
                    e.failure == AiFailure.EMPTY -> return Gen("")
                    else -> return Gen(null, AgentFailure.MODEL, e.failure)
                }
            } catch (e: Throwable) {
                return Gen(null, AgentFailure.MODEL, AiFailure.UNKNOWN)
            }
        }
    }

    private companion object {
        const val SHRINK = 0.6f
        const val MAX_SHRINKS = 3
        const val MAX_BUSY_WAITS = 3
        const val BUSY_BASE_MS = 800L
    }
}
