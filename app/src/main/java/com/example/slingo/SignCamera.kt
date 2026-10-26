package com.example.slingo

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

private const val TAG = "SignCamera"

// MediaPipe 손 랜드마크 21점을 잇는 뼈대 연결(스켈레톤). 오버레이 선을 그릴 때 사용.
private val HAND_CONNECTIONS: List<Pair<Int, Int>> = listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4,        // 엄지
    0 to 5, 5 to 6, 6 to 7, 7 to 8,        // 검지
    5 to 9, 9 to 10, 10 to 11, 11 to 12,   // 중지
    9 to 13, 13 to 14, 14 to 15, 15 to 16, // 약지
    13 to 17, 17 to 18, 18 to 19, 19 to 20,// 소지
    0 to 17,                               // 손바닥 아랫변
)

// 프레임 분석 해상도(성능/정확도 균형). 프리뷰와 별개로 분석에만 적용.
// 손 랜드마커 내부 입력은 192x192 라 과도한 해상도는 변환/추론 비용만 늘린다.
// 320x240 도 192² 의 1.6배라 근거리 인식엔 충분하며 검출 처리량이 오른다.
private val ANALYSIS_SIZE = Size(320, 240)

// 슬라이딩 윈도우 길이(프레임 수) / 예측 주기 / 최소 처리 간격(ms).
// 추론 1회가 ~80ms 로 무거워 CPU 를 점유하므로 8프레임에 1회로 낮춰 검출과의 경합을 줄인다.
private const val WIN_LEN = 30
private const val PRED_STEP = 8
private const val MIN_DETECT_INTERVAL_MS = 40L

// 포즈(어깨) 추론 주기: 손보다 느리게 변하므로 N 프레임에 한 번만 돌리고 결과를 캐시한다.
// 어깨는 거의 안 움직여 5프레임에 1회로 줄여도 정확도 손실 없이 검출 부하를 낮춘다.
private const val POSE_EVERY = 5

// 성능 측정 로깅 스위치. 병목(랜드마크 검출 처리량 vs LSTM 추론 비용)을 logcat 으로 확인할 때 사용.
// 병목 확정 후 false 로 끄면 된다. (태그: SignCamera)
private const val TIMING = true

// 오버레이 렌더링에 필요한 한 프레임의 상태.
// hands 는 [손][랜드마크] 순서의 정규화 좌표(0~1, 미러링됨), img* 는 회전 보정 후 이미지 크기.
private data class SignUiState(
    val hands: List<List<Offset>> = emptyList(),
    val imgWidth: Int = 0,
    val imgHeight: Int = 0,
    val label: String? = null,
    val prob: Float = 0f,
)

/**
 * CameraX 프리뷰 + (선택) 프레임 분석기.
 * preferFront=true 면 전면 카메라 우선, 실패 시 후면으로 폴백한다.
 * onFacingResolved 로 실제로 바인딩된 카메라가 전면인지 알려준다(오버레이 좌우 반전 판단에 사용).
 */
@Composable
fun WebcamPreview(
    modifier: Modifier = Modifier,
    preferFront: Boolean = true,
    onFacingResolved: (Boolean) -> Unit = {},
    analyzer: ((ImageProxy) -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = context as LifecycleOwner
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(analysisExecutor) {
        onDispose { analysisExecutor.shutdown() }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                val provider = providerFuture.get()

                val previewSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build()
                val analysisSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            ANALYSIS_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val preview = Preview.Builder()
                    .setResolutionSelector(previewSelector)
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }

                val useCases = mutableListOf<UseCase>(preview)
                if (analyzer != null) {
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(analysisSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()
                        .also { it.setAnalyzer(analysisExecutor) { proxy -> analyzer(proxy) } }
                    useCases.add(analysis)
                }

                fun bind(selector: CameraSelector, front: Boolean): Boolean = try {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, selector, *useCases.toTypedArray())
                    onFacingResolved(front)
                    true
                } catch (e: Exception) {
                    Log.e(TAG, "카메라 바인딩 실패: front=$front", e)
                    false
                }

                val primary = if (preferFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val fallback = if (preferFront) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                if (!bind(primary, preferFront)) {
                    Log.w(TAG, "우선 카메라 실패 → 폴백 카메라로 재시도")
                    if (!bind(fallback, !preferFront)) {
                        Log.e(TAG, "전면/후면 모두 바인딩 실패. 에뮬레이터 카메라(webcam0)와 macOS 카메라 권한을 확인하세요.")
                    }
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = modifier.fillMaxSize(),
    )
}

// 인식 파이프라인이 프레임 간 공유하는 가변 상태 묶음.
private class SignPipeline {
    val ring = ArrayDeque<FloatArray>()
    var counter = 0
    val clearRing = AtomicBoolean(false)
    val lastRunMs = AtomicLong(0L)
    // 추론은 무거우므로 백그라운드 워커로 넘긴다. 동시에 1개만 실행(그 사이 프레임은 예측 건너뜀).
    val predicting = AtomicBoolean(false)
    // 워커가 낸 최신 예측 결과(오버레이 라벨 표시에 재사용).
    @Volatile var lastLabel: String? = null
    @Volatile var lastProb: Float = 0f
    // 손 결과보다 느리게 갱신되는 몸통 특징을 캐시.
    val body = AtomicReference(SignFeatureExtractor.BodyFeat.EMPTY)
    // LIVE_STREAM 은 단조 증가 timestamp 를 요구한다.
    val tsGen = AtomicLong(0L)
    val frameNo = AtomicLong(0L)
    // 회전 보정 후 이미지 크기(오버레이 종횡비용). 카메라/방향 고정이라 상수.
    @Volatile var imgW = 0
    @Volatile var imgH = 0
    // imageInfo.rotationDegrees. 랜드마크를 업라이트 좌표로 보정할 때 사용.
    @Volatile var rotationDegrees = 0

    // ===== 성능 측정용(TIMING) 통계 =====
    // 손 콜백 통계는 콜백 스레드에서만, 추론 통계는 워커 스레드에서만 만지므로 락 불필요.
    var cbLastMs = 0L
    var cbIntervalSum = 0L
    var cbCount = 0
    var predCount = 0
    var predTotalNs = 0L
}

/**
 * 실시간 수어 인식 뷰. 카메라 프리뷰 위에 손 랜드마크 오버레이를 그리고,
 * 슬라이딩 윈도우로 모은 특징을 SignModel 로 추론해 onPrediction(label, prob) 을 콜백한다.
 * targetWord 가 바뀌면 윈도우를 비워 이전 단어의 잔상이 섞이지 않게 한다.
 *
 * 성능: 손/포즈 랜드마커는 GPU delegate + RunningMode.LIVE_STREAM(비동기) 로 동작한다.
 * LIVE_STREAM 은 내부 손 트래킹으로 매 프레임 팜 디텍션을 재실행하지 않아 훨씬 빠르다.
 * 포즈는 POSE_EVERY 프레임마다만 돌려 어깨 특징을 캐시 재사용한다.
 * 회전은 ImageProcessingOptions 로 MediaPipe 에 위임하고, 좌우반전은 특징 좌표계에서
 * 처리해(SignFeatureExtractor) 프레임마다 Bitmap 을 재생성하지 않는다.
 */
@Composable
fun SignRecognitionView(
    modifier: Modifier = Modifier,
    targetWord: String? = null,
    onPrediction: (label: String, prob: Float) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current

    var state by remember { mutableStateOf(SignUiState()) }
    var isFront by remember { mutableStateOf(true) }

    val model = remember {
        runCatching { SignModel.getInstance(context) }
            .onFailure { Log.e(TAG, "SignModel 로드 실패", it) }
            .getOrNull()
    }

    val pipeline = remember { SignPipeline() }
    // 무거운 LSTM 추론을 MediaPipe 콜백 스레드에서 떼어내는 전용 워커.
    val predictExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(predictExecutor) { onDispose { predictExecutor.shutdown() } }
    val onPredictionState = rememberUpdatedState(onPrediction)
    // 콜백 스레드에서 Compose 상태를 갱신하기 위한 안정 참조.
    val onStateRef = remember { { s: SignUiState -> state = s } }

    // 실기기는 GPU delegate, 에뮬레이터는 미지원이 잦아 CPU 로 폴백.
    val delegate = remember { if (DeviceUtils.isEmulator()) Delegate.CPU else Delegate.GPU }
    if (TIMING) LaunchedEffect(Unit) {
        Log.i(TAG, "delegate=$delegate emulator=${DeviceUtils.isEmulator()} device=${Build.MANUFACTURER} ${Build.MODEL}")
    }

    val handLandmarker = remember(model) {
        val base = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setResultListener { result: HandLandmarkerResult, image: MPImage ->
                handleHand(result, image, model, pipeline, predictExecutor, onStateRef) { l, p ->
                    onPredictionState.value(l, p)
                }
            }
            .setErrorListener { e -> Log.w(TAG, "손 인식 실패", e) }
            .build()
        HandLandmarker.createFromOptions(context, options)
    }

    val poseLandmarker = remember {
        val base = BaseOptions.builder()
            .setModelAssetPath("pose_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setResultListener { result: PoseLandmarkerResult, _: MPImage ->
                pipeline.body.set(SignFeatureExtractor.extractBody(result, pipeline.rotationDegrees))
            }
            .setErrorListener { e -> Log.w(TAG, "포즈 인식 실패", e) }
            .build()
        PoseLandmarker.createFromOptions(context, options)
    }

    // 목표 단어가 바뀌면 다음 프레임에서 윈도우를 리셋.
    LaunchedEffect(targetWord) { pipeline.clearRing.set(true) }

    DisposableEffect(handLandmarker, poseLandmarker) {
        onDispose {
            handLandmarker.close()
            poseLandmarker.close()
        }
    }

    val analyzer = remember(handLandmarker, poseLandmarker) {
        { proxy: ImageProxy ->
            submitFrame(proxy, handLandmarker, poseLandmarker, pipeline)
        }
    }

    Box(modifier = modifier) {
        WebcamPreview(
            modifier = Modifier.fillMaxSize(),
            preferFront = true,
            onFacingResolved = { isFront = it },
            analyzer = analyzer,
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = state
            if (s.hands.isEmpty() || s.imgWidth == 0 || s.imgHeight == 0) return@Canvas

            // 분석 이미지를 캔버스에 center-crop 으로 맞춘 좌표 변환.
            val scale = max(size.width / s.imgWidth, size.height / s.imgHeight)
            val dx = (size.width - s.imgWidth * scale) / 2f
            val dy = (size.height - s.imgHeight * scale) / 2f
            val lineColor = Color(0xFFF06CC6)
            val pointColor = Color(0xFFE23AA8)

            fun map(p: Offset): Offset {
                // 오버레이 좌표는 미러링(전면 프리뷰) 기준. 후면은 되돌린다.
                val px = if (isFront) p.x else 1f - p.x
                return Offset(px * s.imgWidth * scale + dx, p.y * s.imgHeight * scale + dy)
            }

            for (hand in s.hands) {
                for ((a, b) in HAND_CONNECTIONS) {
                    if (a < hand.size && b < hand.size) {
                        drawLine(lineColor, map(hand[a]), map(hand[b]), strokeWidth = 6f)
                    }
                }
                for (pt in hand) {
                    drawCircle(pointColor, radius = 7f, center = map(pt))
                }
            }
        }
    }
}

// 카메라 프레임을 랜드마커에 비동기 제출한다. 분석 스레드에서만 호출(단조 timestamp 보장).
// Bitmap 은 한 번만 생성(toBitmap)하고, 회전은 ImageProcessingOptions 로 위임한다.
private fun submitFrame(
    proxy: ImageProxy,
    hand: HandLandmarker,
    pose: PoseLandmarker,
    p: SignPipeline,
) {
    val now = SystemClock.uptimeMillis()
    if (now - p.lastRunMs.get() < MIN_DETECT_INTERVAL_MS) {
        proxy.close()
        return
    }
    p.lastRunMs.set(now)

    var bitmap: Bitmap? = null
    try {
        bitmap = proxy.toBitmap() // RGBA_8888, proxy 와 독립된 복사본
        val rotation = proxy.imageInfo.rotationDegrees
        p.rotationDegrees = rotation
        // 회전 보정 후의 이미지 크기(오버레이 종횡비용).
        if (rotation == 90 || rotation == 270) {
            p.imgW = bitmap.height; p.imgH = bitmap.width
        } else {
            p.imgW = bitmap.width; p.imgH = bitmap.height
        }

        val mpImage = BitmapImageBuilder(bitmap).build()
        val ipo = ImageProcessingOptions.builder()
            .setRotationDegrees(rotation)
            .build()
        val ts = p.tsGen.incrementAndGet()

        hand.detectAsync(mpImage, ipo, ts)
        if (p.frameNo.incrementAndGet() % POSE_EVERY == 0L) {
            pose.detectAsync(mpImage, ipo, ts)
        }
        // bitmap 은 비동기 그래프가 참조 중이므로 recycle 하지 않는다(GC 회수).
    } catch (e: Exception) {
        Log.w(TAG, "프레임 제출 실패", e)
    } finally {
        proxy.close()
    }
}

// 손 랜드마크 결과 콜백(MediaPipe 스레드). 캐시된 몸통 특징과 합쳐 슬라이딩 윈도우에
// 축적하고 주기적으로 모델을 추론한다. 오버레이 상태도 갱신.
private fun handleHand(
    result: HandLandmarkerResult,
    image: MPImage,
    model: SignModel?,
    p: SignPipeline,
    predictExecutor: java.util.concurrent.ExecutorService,
    onState: (SignUiState) -> Unit,
    onPrediction: (String, Float) -> Unit,
) {
    try {
        if (TIMING) {
            // 손 결과 콜백 간격 = 실질 랜드마크 검출 처리량(FPS). 30회마다 평균 로깅.
            val nowCb = SystemClock.elapsedRealtime()
            if (p.cbLastMs != 0L) {
                p.cbIntervalSum += nowCb - p.cbLastMs
                p.cbCount++
                if (p.cbCount % 30 == 0 && p.cbIntervalSum > 0) {
                    val avgMs = p.cbIntervalSum.toDouble() / p.cbCount
                    Log.d(TAG, "hand 검출 평균 간격 = %.1f ms (~%.1f fps)".format(avgMs, 1000.0 / avgMs))
                    p.cbIntervalSum = 0; p.cbCount = 0
                }
            }
            p.cbLastMs = nowCb
        }

        if (p.clearRing.getAndSet(false)) {
            p.ring.clear()
            p.counter = 0
            p.lastLabel = null
            p.lastProb = 0f
        }

        // 오버레이 좌표는 회전 보정 후 미러링(1 - x) 기준으로 저장(전면 프리뷰와 일치).
        val rot = p.rotationDegrees
        val handsForOverlay = result.landmarks().map { lm ->
            lm.map {
                Offset(
                    1f - SignFeatureExtractor.rotX(it.x(), it.y(), rot),
                    SignFeatureExtractor.rotY(it.x(), it.y(), rot),
                )
            }
        }

        val feat = SignFeatureExtractor.build(result, p.body.get(), rot)
        if (feat == null) {
            // 손이 사라지면 윈도우를 서서히 비우고 라벨도 지운다.
            while (p.ring.size > 10) p.ring.removeFirst()
            p.lastLabel = null
            p.lastProb = 0f
        } else {
            p.ring.addLast(feat)
            while (p.ring.size > WIN_LEN) p.ring.removeFirst()
            p.counter++
            // 추론은 워커 스레드로 오프로드해 MediaPipe 콜백을 막지 않는다.
            // 이미 예측이 진행 중이면 이번 프레임은 건너뛴다(최신 프레임 우선).
            if (model != null && p.ring.size >= 6 && p.counter % PRED_STEP == 0 &&
                p.predicting.compareAndSet(false, true)
            ) {
                // ring 은 이 콜백 스레드에서만 변형되므로 여기서 스냅샷을 떠서 넘긴다.
                val snapshot = p.ring.toList()
                predictExecutor.execute {
                    try {
                        val t0 = if (TIMING) SystemClock.elapsedRealtimeNanos() else 0L
                        val pred = model.predict(snapshot)
                        if (TIMING) {
                            p.predTotalNs += SystemClock.elapsedRealtimeNanos() - t0
                            p.predCount++
                            if (p.predCount % 20 == 0) {
                                Log.d(TAG, "LSTM 추론 평균 = %.1f ms (%d회)".format(
                                    p.predTotalNs / p.predCount / 1_000_000.0, p.predCount))
                            }
                        }
                        p.lastLabel = pred.label
                        p.lastProb = pred.prob
                        onPrediction(pred.label, pred.prob)
                    } catch (e: Exception) {
                        Log.w(TAG, "예측 실패", e)
                    } finally {
                        p.predicting.set(false)
                    }
                }
            }
        }

        val w = if (p.imgW != 0) p.imgW else image.width
        val h = if (p.imgH != 0) p.imgH else image.height
        // 오버레이는 매 프레임 부드럽게 갱신하되, 라벨은 워커가 낸 최신 결과를 재사용.
        onState(SignUiState(handsForOverlay, w, h, p.lastLabel, p.lastProb))
    } catch (e: Exception) {
        Log.w(TAG, "손 결과 처리 실패", e)
    }
}
