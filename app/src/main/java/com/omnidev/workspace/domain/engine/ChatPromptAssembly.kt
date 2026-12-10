package com.omnidev.workspace.domain.engine

internal object ChatPromptAssembly {
    fun assemble(base: String, blocks: List<String?>): String {
        val parts = ArrayList<String>(blocks.size + 1)
        parts += base
        blocks.forEach { block ->
            val trimmed = block?.trim()
            if (!trimmed.isNullOrEmpty()) parts += trimmed
        }
        return parts.joinToString("\n")
    }
}
