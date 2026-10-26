package com.example.slingo

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlin.math.sqrt

/**
 * susi.py 의 build_feature_from_frame 을 그대로 옮긴 139차원 특징 추출기.
 *
 * 구성(총 139): right(21*3) + left(21*3) + hand_mask(2) + has_body(1)
 *              + ms(3) + sw(1) + rel_ms(right)(3) + rel_ms(left)(3)
 *
 * 좌표계 주의: 학습(susi.py)은 cv2.flip 으로 좌우반전된 프레임에서 특징을 뽑았다.
 * 과거 구현은 카메라 비트맵을 매 프레임 좌우반전(postScale)해서 이 조건을 맞췄지만,
 * 그 픽셀 복사는 비용이 크다. 그래서 지금은 반전되지 않은 원본 프레임에서 랜드마크를
 * 뽑고, 여기(특징 좌표계)에서 x -> (1 - x) 로 미러링하고 손 좌/우 라벨을 스왑해
 * "좌우반전된 이미지에서 뽑은 것"과 동일한 특징을 재현한다.
 * (MediaPipe handedness 는 셀피=반전 입력을 가정하므로, 반전하지 않은 입력에서는
 *  라벨을 뒤집어야 학습과 일치한다.)
 */
object SignFeatureExtractor {

    const val DIM = 139

    // 회전 보정: MediaPipe 가 돌려주는 원본(미회전 버퍼) 정규화 좌표를
    // 디스플레이 업라이트 정규화 좌표로 변환한다. rot 은 imageInfo.rotationDegrees(시계방향).
    // ImageProcessingOptions 로 회전을 위임해도 출력 랜드마크는 원본 프레임 기준이라 여기서 보정한다.
    private fun norm360(rot: Int): Int = ((rot % 360) + 360) % 360
    fun rotX(x: Float, y: Float, rot: Int): Float = when (norm360(rot)) {
        90 -> 1f - y
        180 -> 1f - x
        270 -> y
        else -> x
    }
    fun rotY(x: Float, y: Float, rot: Int): Float = when (norm360(rot)) {
        90 -> x
        180 -> 1f - y
        270 -> 1f - x
        else -> y
    }

    /** 포즈에서 뽑은 몸통(어깨) 특징. 손보다 느리게 변하므로 별도로 캐시해 재사용한다. */
    class BodyFeat(val hasBody: Boolean, val ms: FloatArray, val sw: Float) {
        companion object {
            val EMPTY = BodyFeat(false, FloatArray(3), 0f)
        }
    }

    /** 포즈 결과 -> 어깨 중점(ms)/너비(sw). 회전 보정 후 미러링(x -> 1-x) 적용. */
    fun extractBody(pose: PoseLandmarkerResult?, rot: Int): BodyFeat {
        if (pose != null && pose.landmarks().isNotEmpty()) {
            val pl = pose.landmarks()[0]
            if (pl.size > 12) {
                val l = pl[11]; val r = pl[12]
                val lx = 1f - rotX(l.x(), l.y(), rot); val rx = 1f - rotX(r.x(), r.y(), rot) // 회전+미러링
                val ly = rotY(l.x(), l.y(), rot); val ry = rotY(r.x(), r.y(), rot)
                val ms = floatArrayOf((lx + rx) / 2f, (ly + ry) / 2f, (l.z() + r.z()) / 2f)
                val dx = lx - rx; val dy = ly - ry; val dz = l.z() - r.z()
                val sw = sqrt(dx * dx + dy * dy + dz * dz) + 1e-6f
                return BodyFeat(true, ms, sw)
            }
        }
        return BodyFeat.EMPTY
    }

    /** MediaPipe 손 결과 + 캐시된 몸통 특징 -> 139차원 특징. 양손 모두 없으면 null. */
    fun build(hand: HandLandmarkerResult?, body: BodyFeat, rot: Int): FloatArray? {
        val hasBody = body.hasBody
        val ms = body.ms
        val sw = body.sw

        // ===== Hands ===== (x 는 미러링해서 사용)
        var rightNorm: FloatArray? = null
        var leftNorm: FloatArray? = null
        var rightRoot: FloatArray? = null
        var leftRoot: FloatArray? = null

        if (hand != null && hand.landmarks().isNotEmpty()) {
            val handsLm = hand.landmarks()
            val handed = hand.handedness()
            for (h in handsLm.indices) {
                val lm = handsLm[h]
                if (lm.size < 21) continue
                // bbox (너무 작은 검출 제거) — susi.py 와 동일. x 는 미러링 좌표.
                var xMin = Float.MAX_VALUE; var yMin = Float.MAX_VALUE
                var xMax = -Float.MAX_VALUE; var yMax = -Float.MAX_VALUE
                for (p in lm) {
                    val mx = 1f - rotX(p.x(), p.y(), rot)
                    val my = rotY(p.x(), p.y(), rot)
                    if (mx < xMin) xMin = mx; if (mx > xMax) xMax = mx
                    if (my < yMin) yMin = my; if (my > yMax) yMax = my
                }
                if ((xMax - xMin) < 0.03f && (yMax - yMin) < 0.03f) continue

                val root = floatArrayOf(1f - rotX(lm[0].x(), lm[0].y(), rot), rotY(lm[0].x(), lm[0].y(), rot), lm[0].z())
                val norm = normalizeHand(lm, rot)
                // 반전하지 않은 입력이므로 handedness 를 스왑해 학습(반전 입력) 기준과 맞춘다.
                val raw = if (h < handed.size && handed[h].isNotEmpty())
                    handed[h][0].categoryName() else "Left"
                val label = if (raw == "Right") "Left" else "Right"
                if (label == "Right") {
                    rightNorm = norm; rightRoot = root
                } else {
                    leftNorm = norm; leftRoot = root
                }
            }
        }

        if (rightNorm == null && leftNorm == null) return null

        val right = rightNorm ?: FloatArray(63)
        val left = leftNorm ?: FloatArray(63)

        val feat = FloatArray(DIM)
        var idx = 0
        System.arraycopy(right, 0, feat, idx, 63); idx += 63
        System.arraycopy(left, 0, feat, idx, 63); idx += 63
        feat[idx++] = if (rightNorm != null) 1f else 0f
        feat[idx++] = if (leftNorm != null) 1f else 0f
        feat[idx++] = if (hasBody) 1f else 0f
        feat[idx++] = ms[0]; feat[idx++] = ms[1]; feat[idx++] = ms[2]
        feat[idx++] = sw
        val relR = relMs(rightRoot, ms, sw, hasBody)
        feat[idx++] = relR[0]; feat[idx++] = relR[1]; feat[idx++] = relR[2]
        val relL = relMs(leftRoot, ms, sw, hasBody)
        feat[idx++] = relL[0]; feat[idx++] = relL[1]; feat[idx++] = relL[2]
        return feat
    }

    /**
     * 손목(0번) 기준 평행이동 후 9번(중지 MCP) 3D 거리로 정규화 -> 21*3=63.
     * x 는 미러링(1 - x) 좌표로 계산한다.
     */
    private fun normalizeHand(lm: List<NormalizedLandmark>, rot: Int): FloatArray {
        val wx = 1f - rotX(lm[0].x(), lm[0].y(), rot); val wy = rotY(lm[0].x(), lm[0].y(), rot); val wz = lm[0].z()
        // scale = ||lm[9] - wrist||
        val mx = (1f - rotX(lm[9].x(), lm[9].y(), rot)) - wx
        val my = rotY(lm[9].x(), lm[9].y(), rot) - wy
        val mz = lm[9].z() - wz
        val scale = sqrt(mx * mx + my * my + mz * mz) + 1e-6f
        val out = FloatArray(63)
        var o = 0
        for (i in 0 until 21) {
            out[o++] = ((1f - rotX(lm[i].x(), lm[i].y(), rot)) - wx) / scale
            out[o++] = (rotY(lm[i].x(), lm[i].y(), rot) - wy) / scale
            out[o++] = (lm[i].z() - wz) / scale
        }
        return out
    }

    private fun relMs(root: FloatArray?, ms: FloatArray, sw: Float, hasBody: Boolean): FloatArray {
        if (root == null || !hasBody || sw <= 0f) return FloatArray(3)
        return floatArrayOf((root[0] - ms[0]) / sw, (root[1] - ms[1]) / sw, (root[2] - ms[2]) / sw)
    }
}
