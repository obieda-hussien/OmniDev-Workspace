package com.omnidev.workspace.data.db.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A persistent fact or rule stored in the agent's long-term knowledge base.
 *
 * The agent can call `remember_fact` to store new entries and `search_knowledge`
 * to retrieve relevant entries before composing a response.
 *
 * @property id Auto-generated primary key.
 * @property category Broad grouping tag (e.g. "user_preference", "architecture", "project_rule").
 * @property content The natural-language fact or rule.
 * @property tags Comma-separated search tags for fuzzy retrieval.
 * @property createdAt Unix timestamp (ms) of when this snippet was created.
 * @property validFrom Unix timestamp (ms) when this fact became valid.
 * @property validTo Unix timestamp (ms) when this fact stopped being current; null means current.
 * @property recordedAt Unix timestamp (ms) when this row was recorded.
 * @property invalidatedAt Unix timestamp (ms) when this row was invalidated; null means not invalidated.
 * @property sourceType What produced this fact (for example "chat_message"); blank means unknown.
 * @property sourceRef Stable reference to the producing message or run; blank means unknown.
 */
@Entity(tableName = "knowledge_snippets")
data class KnowledgeSnippet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val content: String,
    val tags: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val validFrom: Long = System.currentTimeMillis(),
    val validTo: Long? = null,
    val recordedAt: Long = System.currentTimeMillis(),
    val invalidatedAt: Long? = null,
    val sourceType: String = "",
    val sourceRef: String = ""
)
