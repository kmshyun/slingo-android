package com.example.slingo

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * susi.py 의 BiLSTMClassifier 를 순수 Kotlin 으로 재현한 추론 엔진.
 *
 * best_lstm.pt(2층 양방향 LSTM, hidden=192, input=139, 클래스 수는 sign_model.json 의 labels) 의 가중치를
 * assets/sign_lstm.bin(raw float32) + assets/sign_model.json(라벨/설정/검증값) 로
 * 미리 추출해 두었고, 여기서 그대로 로드해 forward 를 계산한다.
 *
 * TFLite/ONNX 변환 없이 동작하므로 추가 런타임 의존성이 없다.
 */
class SignModel private constructor(
    val labels: List<String>,
    private val inputDim: Int,
    private val hidden: Int,
    private val numClasses: Int,
    private val l0f: Dir,
    private val l0r: Dir,
    private val l1f: Dir,
    private val l1r: Dir,
    private val lnW: FloatArray,
    private val lnB: FloatArray,
    private val fcW: FloatArray,
    private val fcB: FloatArray,
) {
    // BiLSTM 의 정방향/역방향은 서로 독립이라 한 방향을 데몬 워커에 맡겨 병렬 계산한다.
    // 예측은 항상 1개만 in-flight(SignCamera 에서 보장)라 스레드 2개면 충분하다.
    private val par = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "sign-lstm").apply { isDaemon = true }
    }
    /** LSTM 한 방향/한 레이어. wih:(4H,inDim), whh:(4H,H), b:(4H) row-major */
    private class Dir(
        val wih: FloatArray,
        val whh: FloatArray,
        val b: FloatArray,
        val inDim: Int,
        val H: Int,
    ) {
        /** x(T*inDim) 를 순회하며 각 시점 hidden 을 outSeq(T*H, 자연스러운 t순서)에 채운다. */
        fun run(x: FloatArray, T: Int, reverse: Boolean, outSeq: FloatArray) {
            val h = FloatArray(H)
            val c = FloatArray(H)
            val pre = FloatArray(4 * H)
            var t = if (reverse) T - 1 else 0
            val step = if (reverse) -1 else 1
            var count = 0
            while (count < T) {
                val xoff = t * inDim
                var g = 0
                while (g < 4 * H) {
                    var s = b[g]
                    val wihOff = g * inDim
                    var j = 0
                    while (j < inDim) { s += wih[wihOff + j] * x[xoff + j]; j++ }
                    val whhOff = g * H
                    j = 0
                    while (j < H) { s += whh[whhOff + j] * h[j]; j++ }
                    pre[g] = s
                    g++
                }
                var k = 0
                while (k < H) {
                    val i = sigmoid(pre[k])
                    val f = sigmoid(pre[H + k])
                    val gg = tanh(pre[2 * H + k])
                    val o = sigmoid(pre[3 * H + k])
                    val cc = f * c[k] + i * gg
                    c[k] = cc
                    h[k] = o * tanh(cc)
                    outSeq[t * H + k] = h[k]
                    k++
                }
                t += step
                count++
            }
        }
    }

    /** 특징 시퀀스(각 프레임 139차원) → 클래스별 로짓 */
    fun logits(feats: List<FloatArray>): FloatArray {
        val T = feats.size
        val H = hidden
        val x0 = FloatArray(T * inputDim)
        for (t in 0 until T) System.arraycopy(feats[t], 0, x0, t * inputDim, inputDim)

        val fwd0 = FloatArray(T * H)
        val rev0 = FloatArray(T * H)
        // 역방향은 워커에서, 정방향은 현재 스레드에서 동시에 계산.
        val r0 = par.submit { l0r.run(x0, T, true, rev0) }
        l0f.run(x0, T, false, fwd0)
        r0.get()

        // 레이어0 출력 시퀀스: 시점별 [fwd|rev] 이어붙여 2H 차원
        val out0 = FloatArray(T * 2 * H)
        for (t in 0 until T) {
            System.arraycopy(fwd0, t * H, out0, t * 2 * H, H)
            System.arraycopy(rev0, t * H, out0, t * 2 * H + H, H)
        }

        val fwd1 = FloatArray(T * H)
        val rev1 = FloatArray(T * H)
        val r1 = par.submit { l1r.run(out0, T, true, rev1) }
        l1f.run(out0, T, false, fwd1)
        r1.get()

        // 마지막 레이어의 최종 hidden: fwd 는 t=T-1, rev 는 t=0
        val last = FloatArray(2 * H)
        System.arraycopy(fwd1, (T - 1) * H, last, 0, H)
        System.arraycopy(rev1, 0, last, H, H)

        // LayerNorm(2H)
        val ln = layerNorm(last)

        // Linear(2H -> C)
        val logits = FloatArray(numClasses)
        for (cix in 0 until numClasses) {
            var s = fcB[cix]
            val off = cix * 2 * H
            var j = 0
            while (j < 2 * H) { s += fcW[off + j] * ln[j]; j++ }
            logits[cix] = s
        }
        return logits
    }

    /** logits → (최고 클래스 index, 확률, 전체 softmax) */
    fun predict(feats: List<FloatArray>): Prediction {
        val logits = logits(feats)
        val probs = softmax(logits)
        var best = 0
        for (i in probs.indices) if (probs[i] > probs[best]) best = i
        return Prediction(best, labels[best], probs[best], probs)
    }

    private fun layerNorm(x: FloatArray): FloatArray {
        val n = x.size
        var mean = 0f
        for (v in x) mean += v
        mean /= n
        var varv = 0f
        for (v in x) { val d = v - mean; varv += d * d }
        varv /= n // population variance (PyTorch LayerNorm)
        val inv = 1f / sqrt(varv + 1e-5f)
        val out = FloatArray(n)
        for (i in 0 until n) out[i] = (x[i] - mean) * inv * lnW[i] + lnB[i]
        return out
    }

    data class Prediction(
        val index: Int,
        val label: String,
        val prob: Float,
        val probs: FloatArray,
    )

    companion object {
        private const val TAG = "SignModel"

        // 프로세스 전역 싱글턴. 학습/게임 화면 진입마다 5.6MB 가중치를 다시 읽지 않도록 한 번만 로드한다.
        @Volatile private var instance: SignModel? = null

        /** 캐시된 모델을 반환하고, 없으면 한 번만 로드한다(스레드 안전). */
        fun getInstance(context: Context): SignModel {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: load(context.applicationContext).also { instance = it }
            }
        }

        fun sigmoid(v: Float): Float = 1f / (1f + exp(-v))

        fun softmax(logits: FloatArray): FloatArray {
            var mx = Float.NEGATIVE_INFINITY
            for (v in logits) if (v > mx) mx = v
            var sum = 0f
            val out = FloatArray(logits.size)
            for (i in logits.indices) { val e = exp(logits[i] - mx); out[i] = e; sum += e }
            for (i in out.indices) out[i] /= sum
            return out
        }

        fun load(context: Context): SignModel {
            val manifest = JSONObject(readAssetText(context, "sign_model.json"))
            val cfg = manifest.getJSONObject("config")
            val inputDim = cfg.getInt("input_dim")
            val hidden = cfg.getInt("hidden")
            val labelsArr = manifest.getJSONArray("labels")
            val labels = ArrayList<String>(labelsArr.length())
            // macOS 폴더명에서 온 일부 라벨(동사군)이 NFD(분해형)로 저장돼 있어,
            // 소스의 NFC(조합형) 라벨과 == 비교가 실패한다(화면엔 같아 보여도 코드포인트가 다름).
            // 로드 시 NFC 로 정규화해 앱 전역의 라벨 비교(학습/문장/게임)를 일관되게 맞춘다.
            for (i in 0 until labelsArr.length()) {
                labels.add(java.text.Normalizer.normalize(labelsArr.getString(i), java.text.Normalizer.Form.NFC))
            }

            // bin 을 순서(order)대로 슬라이스
            val bytes = readAssetBytes(context, "sign_lstm.bin")
            val fb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val order = manifest.getJSONArray("order")
            val tensors = HashMap<String, FloatArray>()
            for (i in 0 until order.length()) {
                val o = order.getJSONObject(i)
                val name = o.getString("name")
                val shape = o.getJSONArray("shape")
                var count = 1
                for (s in 0 until shape.length()) count *= shape.getInt(s)
                val arr = FloatArray(count)
                fb.get(arr)
                tensors[name] = arr
            }

            fun dir(l: Int, rev: Boolean, inDim: Int): Dir {
                val suf = if (rev) "_reverse" else ""
                return Dir(
                    wih = tensors.getValue("wih_l$l$suf"),
                    whh = tensors.getValue("whh_l$l$suf"),
                    b = tensors.getValue("b_l$l$suf"),
                    inDim = inDim,
                    H = hidden,
                )
            }

            val model = SignModel(
                labels = labels,
                inputDim = inputDim,
                hidden = hidden,
                numClasses = labels.size,
                l0f = dir(0, false, inputDim),
                l0r = dir(0, true, inputDim),
                l1f = dir(1, false, hidden * 2),
                l1r = dir(1, true, hidden * 2),
                lnW = tensors.getValue("ln_w"),
                lnB = tensors.getValue("ln_b"),
                fcW = tensors.getValue("fc_w"),
                fcB = tensors.getValue("fc_b"),
            )
            // 파이썬 레퍼런스와의 검증은 forward pass 를 1회 더 돌리므로 디버그 빌드에서만 실행한다.
            val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (debuggable) model.runSelfTest(manifest)
            return model
        }

        /** 파이썬에서 저장한 레퍼런스 로짓과 비교해 Kotlin 구현이 일치하는지 검증(로그) */
        private fun SignModel.runSelfTest(manifest: JSONObject) {
            try {
                val ref = manifest.optJSONObject("ref") ?: return
                val T = ref.getInt("T")
                val feats = ArrayList<FloatArray>(T)
                for (t in 0 until T) {
                    val f = FloatArray(inputDim)
                    for (d in 0 until inputDim) f[d] = kotlin.math.sin(t * 0.1 + d * 0.01).toFloat()
                    feats.add(f)
                }
                val got = logits(feats)
                val refLogits = ref.getJSONArray("logits")
                var maxErr = 0f
                for (i in got.indices) {
                    val e = kotlin.math.abs(got[i] - refLogits.getDouble(i).toFloat())
                    if (e > maxErr) maxErr = e
                }
                Log.i(TAG, "self-test max abs err vs PyTorch = $maxErr (labels=${labels.size})")
                if (maxErr > 1e-2f) Log.w(TAG, "self-test 오차가 큽니다! 특징/가중치 확인 필요")
            } catch (e: Exception) {
                Log.w(TAG, "self-test 실패", e)
            }
        }

        private fun readAssetText(context: Context, name: String): String =
            context.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

        private fun readAssetBytes(context: Context, name: String): ByteArray =
            context.assets.open(name).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
    }
}
