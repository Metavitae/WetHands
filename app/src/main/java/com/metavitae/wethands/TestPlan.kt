package com.metavitae.wethands

import kotlin.math.hypot

/**
 * The self-test (same idea as LightComm's TEST button, Oct 18): one list of coded steps the person runs
 * alone; the app says what to do, judges what the hand did, and writes every result to tests.csv.
 * While it runs nothing is really tapped, paged or pressed: it only checks what Handloft understood.
 * Codes match the printed plan in the project's CC/Log.
 */
object TestPlan {
    enum class Kind { POINT, TAP, PAGE, SIGN, REST, TAP_RELAX, WATCH }

    /** at = target centre in screen shares; expect = page direction or BACK/HOME/CAST; seconds = REST/RELAX length. */
    /** personal = only on the founder's phones (the "personal" setting), like the signs themselves. */
    data class Step(val code: String, val kind: Kind, val say: String, val at: P? = null, val expect: String = "", val seconds: Int = 0, val personal: Boolean = false, val es: String = "") {
        /** The step's words in the phone's language (Spanish since v0.74: the testers' daily test). */
        fun words() = if (Lang.es() && es.isNotEmpty()) es else say
    }

    /** Target radius, as a share of the screen width (about a fingertip-sized button). */
    const val RADIUS = 0.09f
    const val TIMEOUT_MS = 20_000L
    const val HOLD_MS = 1_000L

    val STEPS = listOf(
        Step("P1", Kind.POINT, "Point: move the star into the circle and keep it there 1 second.", P(0.5f, 0.5f), es = "Apunta: lleva la estrella al círculo y mantenla ahí 1 segundo."),
        Step("P2", Kind.POINT, "Point: move the star into the circle and keep it there 1 second.", P(0.2f, 0.2f), es = "Apunta: lleva la estrella al círculo y mantenla ahí 1 segundo."),
        Step("P3", Kind.POINT, "Point: move the star into the circle and keep it there 1 second.", P(0.8f, 0.85f), es = "Apunta: lleva la estrella al círculo y mantenla ahí 1 segundo."),
        Step("T1", Kind.TAP, "Tap: put the star on the circle and make the victory sign.", P(0.75f, 0.3f), es = "Toque: pon la estrella en el círculo y haz la V."),
        Step("T2", Kind.TAP, "Tap: put the star on the circle and make the victory sign.", P(0.25f, 0.75f), es = "Toque: pon la estrella en el círculo y haz la V."),
        Step("T3", Kind.TAP, "Tap: put the star on the circle and make the victory sign.", P(0.5f, 0.92f), es = "Toque: pon la estrella en el círculo y haz la V."),
        Step("S1", Kind.PAGE, "Page UP: make the OK sign, then move your hand up.", expect = "UP", es = "Página ARRIBA: haz la señal de OK y luego mueve la mano hacia arriba."),
        Step("S2", Kind.PAGE, "Page DOWN: make the OK sign, then move your hand down.", expect = "DOWN", es = "Página ABAJO: haz la señal de OK y luego mueve la mano hacia abajo."),
        Step("S3", Kind.PAGE, "Page LEFT: make the OK sign, then move your hand to the left.", expect = "LEFT", es = "Página IZQUIERDA: haz la señal de OK y luego mueve la mano a la izquierda."),
        Step("S4", Kind.PAGE, "Page RIGHT: make the OK sign, then move your hand to the right.", expect = "RIGHT", es = "Página DERECHA: haz la señal de OK y luego mueve la mano a la derecha."),
        Step("B1", Kind.SIGN, "Back: hold your open hand up for 1.5 seconds.", expect = "BACK", es = "Atrás: levanta la mano abierta 1.5 segundos."),
        Step("H1", Kind.SIGN, "Home: hold a thumbs-up.", expect = "HOME", es = "Inicio: levanta el pulgar y mantenlo."),
        Step("C1", Kind.SIGN, "Cast: hold up three fingers for 1.5 seconds (it won't really cast now).", expect = "CAST", es = "Transmitir: levanta tres dedos 1.5 segundos (ahora no transmite de verdad)."),
        Step("V1", Kind.SIGN, "Volume up: raise only your little finger and hold it a second, then move your hand up (the volume really changes, then goes back).", expect = "VOL_UP", es = "Subir volumen: levanta solo el meñique, mantenlo un segundo y luego sube la mano (el volumen cambia de verdad y luego regresa)."),
        Step("V2", Kind.SIGN, "Volume down: raise only your little finger and hold it a second, then move your hand down (the volume really changes, then goes back).", expect = "VOL_DOWN", es = "Bajar volumen: levanta solo el meñique, mantenlo un segundo y luego baja la mano (el volumen cambia de verdad y luego regresa)."),
        Step("L1", Kind.SIGN, "Hang loose: thumb and little finger out, the other three curled. Hold it 2 seconds (nothing opens now).", expect = "APP:LOOSE", es = "Llamar: pulgar y meñique afuera, los otros tres doblados. Mantenlo 2 segundos (ahora no se abre nada)."),
        Step("M1", Kind.SIGN, "Maps: make a fist and point your thumb to the side. Hold it 2 seconds (nothing opens now).", expect = "MAPS", es = "Mapa: haz un puño y apunta el pulgar de lado, como pidiendo aventón. Mantenlo 2 segundos (ahora no se abre nada)."),
        Step("K1", Kind.SIGN, "Microphone: a closed fist like holding a microphone, nothing sticking out, thumb resting on the index. Hold it 1.5 seconds (nothing opens now).", expect = "MIC", es = "Micrófono: el puño cerrado como si sostuvieras un micrófono, nada afuera, el pulgar sobre el índice. Mantenlo 1.5 segundos (ahora no se abre nada)."),
        Step("Z1", Kind.SIGN, "Big screen: point your finger up and stretch your thumb out to the side, like an L. Keep still 1.5 seconds (nothing changes now).", expect = "ZOOM", es = "Pantalla grande: el índice arriba y el pulgar estirado de lado, como una L. Quédate quieto 1.5 segundos (ahora no cambia nada)."),
        Step("R1", Kind.REST, "Rest: keep your hand in view, relaxed, like watching a video. Do nothing for 20 seconds.", seconds = 20, es = "Descanso: deja la mano a la vista, relajada, como viendo un video. No hagas nada por 20 segundos."),
        Step("R2", Kind.TAP_RELAX, "Tap the circle with the victory sign, then just relax your hand for 10 seconds.", P(0.5f, 0.4f), seconds = 10, es = "Toca el círculo con la V y luego solo relaja la mano por 10 segundos."),
        Step("R3", Kind.REST, "Take your hand away and bring it back, twice, slowly. Nothing should happen. 20 seconds.", seconds = 20, es = "Quita la mano y vuelve a ponerla, dos veces, despacio. No debe pasar nada. 20 segundos."),
        // Swap-hands poses (founder, Oct 25): nothing is judged, Handloft only records how often it sees both hands and how close.
        Step("W1", Kind.WATCH, "Join your palms in front of the camera, like praying. Hold them there 6 seconds.", seconds = 6, es = "Junta las palmas frente a la cámara, como rezando. Mantenlas ahí 6 segundos."),
        Step("W2", Kind.WATCH, "Both hands side by side, touching, palms to the camera. Hold 6 seconds.", seconds = 6, es = "Las dos manos lado a lado, tocándose, con las palmas hacia la cámara. Mantenlas 6 segundos."),
        Step("W3", Kind.WATCH, "Palms together, then open them like a book toward the camera. Hold open 6 seconds.", seconds = 6, es = "Palmas juntas y luego ábrelas como un libro hacia la cámara. Mantenlas abiertas 6 segundos."),
    )

    fun steps(personal: Boolean) = STEPS.filter { personal || !it.personal }

    /** What Handloft understood at one moment. dot = screen shares; action = TAP, UP/DOWN/LEFT/RIGHT, BACK/HOME/CAST. */
    /** shape = the sign and finger numbers when an action fired (founder, Oct 29: stray actions should explain themselves). */
    data class Seen(val now: Long, val dot: P?, val action: String? = null, val tapAt: P? = null, val hands: Int = -1, val gap: Float = -1f, val shape: String = "")

    data class Result(val pass: Boolean, val got: String, val ms: Long, val missPx: Int = -1, val strays: Int = 0)

    /**
     * Judges one step from what Handloft understood. [aspect] = screen height / width, so distances on a tall
     * screen are measured in true proportion. Returns null while the step is still going.
     */
    class Judge(private val step: Step, private val start: Long, private val widthPx: Int, private val aspect: Float) {
        private var inSince = -1L
        private var tapped: Long = -1
        private var tapMiss = -1
        private var strays = 0
        private val actions = mutableListOf<String>()
        private var pics = 0; private val count = IntArray(3); private var minGap = 9f

        private fun dist(a: P, b: P) = hypot(a.x - b.x, (a.y - b.y) * aspect)

        fun see(s: Seen): Result? {
            val ms = s.now - start
            val a = s.action
            // on the resting steps every action is written with the hand's shape, so a stray one shows what Handloft saw
            if (a != null) actions += if (s.shape.isNotEmpty() && (step.kind == Kind.REST || step.kind == Kind.TAP_RELAX)) "$a [${s.shape}]" else a
            when (step.kind) {
                Kind.POINT -> {
                    if (a != null) strays++
                    val inside = s.dot != null && dist(s.dot, step.at!!) <= RADIUS
                    if (!inside) inSince = -1 else if (inSince < 0) inSince = s.now
                    if (inSince >= 0 && s.now - inSince >= HOLD_MS) return Result(true, "held inside", ms, strays = strays)
                }
                Kind.TAP -> if (a != null) {
                    if (a != "TAP" || s.tapAt == null) return Result(false, a, ms)
                    val miss = dist(s.tapAt, step.at!!)
                    return Result(miss <= RADIUS, "TAP", ms, (miss * widthPx).toInt())
                }
                Kind.PAGE, Kind.SIGN -> if (a != null) return Result(a == step.expect, a, ms)
                Kind.WATCH -> {
                    if (s.hands >= 0) { pics++; count[s.hands.coerceAtMost(2)]++; if (s.gap >= 0) minGap = minOf(minGap, s.gap) }
                    if (ms < step.seconds * 1000L) return null
                    fun pc(n: Int) = if (pics == 0) 0 else count[n] * 100 / pics
                    return Result(true, "both hands ${pc(2)}%, one ${pc(1)}%, none ${pc(0)}% of $pics pictures" +
                        if (minGap < 9f) "; wrists closest %.2f".format(java.util.Locale.US, minGap) else "", ms)
                }
                Kind.REST -> {
                    if (a != null) strays++
                    if (ms >= step.seconds * 1000L) return Result(strays == 0, if (strays == 0) "nothing" else actions.joinToString(" "), ms, strays = strays)
                    return null
                }
                Kind.TAP_RELAX -> {
                    if (a != null) {
                        if (tapped < 0 && a == "TAP" && s.tapAt != null) {
                            val miss = dist(s.tapAt, step.at!!)
                            tapMiss = (miss * widthPx).toInt()
                            if (miss > RADIUS) return Result(false, "TAP outside", ms, tapMiss)
                            tapped = s.now
                        } else strays++
                    }
                    if (tapped >= 0 && s.now - tapped >= step.seconds * 1000L)
                        return Result(strays == 0, if (strays == 0) "TAP then nothing" else actions.joinToString(" "), ms, tapMiss, strays)
                }
            }
            if (ms >= TIMEOUT_MS + step.seconds * 1000L) return Result(false, "timed out" + if (actions.isEmpty()) "" else " (" + actions.joinToString(" ") + ")", ms, tapMiss, strays)
            return null
        }
    }
}
