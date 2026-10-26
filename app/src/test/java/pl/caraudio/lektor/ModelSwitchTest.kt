package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSwitchTest {
    @Test
    fun recognizesSwitches() {
        assertEquals(true, Assistant.modelSwitch("zmień model na lepszy"))
        assertEquals(true, Assistant.modelSwitch("przełącz na mocniejszy model"))
        assertEquals(false, Assistant.modelSwitch("wróć do taniego modelu"))
        assertEquals(false, Assistant.modelSwitch("wróć do podstawowego modelu"))
    }

    @Test
    fun ignoresOtherQuestions() {
        assertNull(Assistant.modelSwitch("jaka jest lepsza droga do Krakowa"))
        assertNull(Assistant.modelSwitch("opowiedz mi o modelu atomu Bohra i dlaczego jest lepszy od poprzedniego w historii fizyki"))
    }
}
