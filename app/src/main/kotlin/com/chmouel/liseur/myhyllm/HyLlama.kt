package com.chmouel.liseur.myhyllm

import android.content.Context
import com.suhel.llamabro.ContextSize
import com.suhel.llamabro.LlamaBro
import com.suhel.llamabro.Model
import com.suhel.llamabro.ModelSource
import com.suhel.llamabro.chat.ChatEvent
import com.suhel.llamabro.chat.ChatRequest
import com.suhel.llamabro.chat.Message
import com.suhel.llamabro.chat
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The in-process engine: llama-bro embeds llama.cpp's server core inside
 * the app, which is the only route Android allows — exec'ing a downloaded
 * binary is blocked by SELinux on modern devices (measured on the reader's
 * phone: EACCES from forkAndExec). One model at a time; it loads on first
 * use and is released explicitly (idle stop or file deletion).
 */
internal class HyLlama(
    context: Context,
    private val store: HyStore,
) {
    private val llama = LlamaBro.create(context.applicationContext)
    private val lock = Mutex()

    private var model: Model? = null

    /**
     * One stateless chat answer for [prompt]. Loads the model on first use
     * (about five seconds for the 1.35 GB GGUF on a mid-range phone).
     */
    suspend fun complete(prompt: String): String = lock.withLock {
        check(store.isModelReady()) { "model not downloaded" }
        val active = model ?: llama.loadModel(
            ModelSource.file(store.modelFile.absolutePath),
        ) {
            contextSize = ContextSize.Fixed(CONTEXT)
            threads = THREADS
        }.also { model = it }
        val answer = StringBuilder()
        // One operation at a time per model; the mutex above guarantees it.
        active.chat(ChatRequest {
            messages(Message.user(prompt))
            sampling {
                // The model card's and LightRead's measured settings.
                temperature = 0.2f
                topP = 0.6f
                topK = 20
                repeatPenalty = 1.05f
                seed = 42L
                maxTokens = 512
            }
        }).collect { event ->
            if (event is ChatEvent.ContentDelta) answer.append(event.delta)
        }
        answer.toString()
    }

    /** Frees the model's native memory; the next translation loads again. */
    suspend fun unload() = lock.withLock {
        model?.close()
        model = null
    }

    private companion object {
        /** One paragraph per request; 4096 is what the pair proved enough. */
        const val CONTEXT = 4096

        /** 6 measured slightly faster than 4 on the reader's phone. */
        const val THREADS = 6
    }
}
