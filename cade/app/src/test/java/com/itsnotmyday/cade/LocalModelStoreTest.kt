package com.itsnotmyday.cade

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelStoreTest {
    @Test
    fun rejectsExplicitGemmaGpuArtifactNames() {
        assertTrue(LocalModelStore.isGpuArtifact("gemma-4-E2B-it-gpu.litertlm"))
        assertTrue(LocalModelStore.isGpuArtifact("gemma-4-E4B-it-gpu.litertlm"))
        assertTrue(LocalModelStore.isGpuArtifact("model_gpu.litertlm"))
    }

    @Test
    fun acceptsCpuAndGenericLitertLmArtifacts() {
        assertFalse(LocalModelStore.isGpuArtifact("gemma-4-E2B-it.litertlm"))
        assertFalse(LocalModelStore.isGpuArtifact("mobile_actions_q8_ekv1024.litertlm"))
        assertFalse(LocalModelStore.isGpuArtifact("model.litertlm"))
    }
}
