/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.finance

import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.brain.Prompts
import com.skynet.jarvis.core.Event
import com.skynet.jarvis.core.EventBus

/** Text from an SMS / notification → parsed → (LLM-categorised if unknown) → ledger → alerts → rules. */
class Finance(
    private val ledger: Ledger,
    private val budget: BudgetWatcher,
    private val llm: LlmBrain,
    private val events: EventBus,
) {
    private val valid = setOf("food", "groceries", "travel", "shopping", "bills", "entertainment", "health", "other")

    suspend fun ingest(text: String, source: String) {
        var p = TransactionParser.parse(text) ?: return
        if (p.isDebit && p.category == "other" && llm.available) {
            val guess = llm.generate(Prompts.categorize(p.merchant, p.raw))
                ?.lowercase()?.trim()?.trim('.', '"')?.substringBefore(' ')
            if (guess in valid) p = p.copy(category = guess!!)
        }
        val txn = ledger.record(p, source) ?: return
        budget.check(txn)
        events.dispatch(Event.TransactionRecorded(txn))
    }
}
