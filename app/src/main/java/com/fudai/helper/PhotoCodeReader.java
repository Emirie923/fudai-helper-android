package com.fudai.helper;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 读取手机相册里最新的一张图片（或相机刚拍的照片），用 ML Kit 离线中文文字识别提取 9 位邀请码。
 * 典型可识别格式：344090780、350 453 919、350-453-919。
 */
final class PhotoCodeReader {

    private static final long OCR_TIMEOUT_SECONDS = 30;
    private static volatile TextRecognizer sRecognizer;
    private static final java.util.concurrent.atomic.AtomicBoolean sWarmUpStarted =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** OCR 输入长边上限：超过则等比缩小，邀请码字号较大，缩小后不影响识别但明显提速。 */
    private static final int OCR_MAX_SIDE = 1600;
    /** 一串数字（允许中间有空格/横线分隔），至少 7 位、最多 22 位。 */
    private static final Pattern DIGIT_RUN = Pattern.compile("\\d[\\d \\t\\u00A0\\u3000-]{5,20}\\d");
    private static final Pattern PLAIN_NINE = Pattern.compile("(?<!\\d)\\d{9}(?!\\d)");

    private PhotoCodeReader() {
    }

    /** 识别结果：9 位邀请码（可能为 null）+ 对应的照片 Uri。 */
    static final class Result {
        final String code;
        final Uri photoUri;

        Result(String code, Uri photoUri) {
            this.code = code;
            this.photoUri = photoUri;
        }
    }

    /** 识别相册最新一张照片里的 9 位邀请码；找不到返回 code=null，读图/识别出错抛异常。 */
    static Result recognizeLatest(Context context) throws Exception {
        Uri uri = latestImageUri(context);
        if (uri == null) {
            throw new IllegalStateException("相册里没有找到任何图片");
        }
        String code = extractCode(recognizeText(context, uri));
        return new Result(code, uri);
    }

    /** 识别指定图片（如相机刚拍的照片）里的 9 位邀请码；找不到返回 null。 */
    static String recognizeCode(Context context, Uri uri) throws Exception {
        return extractCode(recognizeText(context, uri));
    }

    /** 识别内存位图（如当前屏幕截图）里的 9 位邀请码；找不到返回 null。 */
    static String recognizeBitmap(Bitmap bitmap) throws Exception {
        InputImage image = InputImage.fromBitmap(bitmap, 0);
        return extractCode(processImage(image));
    }

    /** 识别内存位图，同时返回 OCR 原文（识别失败时用于日志提示）。 */
    static final class OcrOutcome {
        final String code;
        final String text;

        OcrOutcome(String code, String text) {
            this.code = code;
            this.text = text;
        }
    }

    static OcrOutcome recognizeBitmapOutcome(Bitmap bitmap) throws Exception {
        Bitmap scaled = null;
        Bitmap input = bitmap;
        try {
            int w = bitmap.getWidth(), h = bitmap.getHeight();
            int longest = Math.max(w, h);
            if (longest > OCR_MAX_SIDE) {
                float ratio = (float) OCR_MAX_SIDE / longest;
                scaled = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)), true);
                if (scaled != bitmap) input = scaled;
            }
            Text t = processImage(InputImage.fromBitmap(input, 0));
            return new OcrOutcome(extractCode(t), t.getText());
        } finally {
            if (scaled != null && scaled != bitmap) {
                try { scaled.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    /** 按加入相册时间取最新一张图片。 */
    private static Uri latestImageUri(Context context) {
        ContentResolver resolver = context.getContentResolver();
        String[] projection = {MediaStore.Images.Media._ID};
        String sort = MediaStore.Images.Media.DATE_ADDED + " DESC, " + MediaStore.Images.Media._ID + " DESC";
        Cursor cursor = null;
        try {
            cursor = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null, sort);
            if (cursor == null || !cursor.moveToFirst()) return null;
            long id = cursor.getLong(0);
            return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private static Text recognizeText(Context context, Uri uri) throws Exception {
        return processImage(InputImage.fromFilePath(context, uri));
    }

    private static TextRecognizer recognizer() {
        TextRecognizer r = sRecognizer;
        if (r == null) {
            synchronized (PhotoCodeReader.class) {
                r = sRecognizer;
                if (r == null) {
                    r = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                    sRecognizer = r;
                }
            }
        }
        return r;
    }

    /** 后台预热中文 OCR（创建识别器并用空白小图触发模型加载），识屏点击后可以直接开始识别。 */
    static void warmUpAsync() {
        if (!sWarmUpStarted.compareAndSet(false, true)) return;
        new Thread(() -> {
            Bitmap bmp = null;
            try {
                bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
                final Bitmap warm = bmp;
                recognizer().process(InputImage.fromBitmap(warm, 0))
                        .addOnCompleteListener(t -> {
                            try {
                                warm.recycle();
                            } catch (Exception ignored) {
                            }
                        });
            } catch (Exception e) {
                if (bmp != null) {
                    try {
                        bmp.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "ocr-warmup").start();
    }

    /** 全局复用同一个中文 TextRecognizer，避免每次识屏都重新创建、加载和关闭模型。 */
    private static Text processImage(InputImage image) throws Exception {
        TextRecognizer recognizer = recognizer();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Text> result = new AtomicReference<>(null);
        AtomicReference<Exception> error = new AtomicReference<>(null);
        recognizer.process(image)
                .addOnSuccessListener(text -> {
                    result.set(text);
                    latch.countDown();
                })
                .addOnFailureListener(e -> {
                    error.set(e);
                    latch.countDown();
                });
        if (!latch.await(OCR_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("文字识别超时，请重试");
        }
        Exception e = error.get();
        if (e != null) {
            String m = e.getMessage();
            throw new IllegalStateException("文字识别失败：" + (m == null || m.isEmpty() ? e.getClass().getSimpleName() : m));
        }
        return result.get();
    }

    /**
     * 从 OCR 结果里挑出 9 位数字。
     * 多组 9 位数字同时存在时，取字号（行高）最大的那一组，即图片中最醒目的邀请码。
     */
    static String extractCode(Text text) {
        if (text == null) return null;
        String best = null;
        int bestHeight = -1;
        for (Text.TextBlock block : text.getTextBlocks()) {
            if (block.getLines() == null) continue;
            for (Text.Line line : block.getLines()) {
                String code = extractCodeFromString(line.getText());
                if (code == null) continue;
                int height = line.getBoundingBox() == null ? 0 : line.getBoundingBox().height();
                if (height > bestHeight) {
                    bestHeight = height;
                    best = code;
                }
            }
        }
        if (best != null) return best;
        // 兜底 1：同一个文本块内被换行拆开的数字（例如「344」「225」「850」分三行显示）
        for (Text.TextBlock block : text.getTextBlocks()) {
            if (block.getLines() == null) continue;
            StringBuilder sb = new StringBuilder();
            for (Text.Line line : block.getLines()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(line.getText());
            }
            String code = extractCodeFromString(sb.toString());
            if (code != null) return code;
        }
        // 兜底 2：整段文本拼成一行里连续 9 位数字
        String whole = text.getText();
        if (whole == null) return null;
        return extractCodeFromString(whole.replace('\n', ' '));
    }

    /** 从一段文字里提取 9 位数字（支持空格/横线分隔）；没有返回 null。 */
    static String extractCodeFromString(String raw) {
        if (raw == null) return null;
        String normalized = normalizeDigits(raw);
        Matcher m = DIGIT_RUN.matcher(normalized);
        while (m.find()) {
            String digits = m.group().replaceAll("[^0-9]", "");
            if (digits.length() == 9) return digits;
        }
        Matcher plain = PLAIN_NINE.matcher(normalized);
        if (plain.find()) return plain.group();
        return null;
    }

    /** 全角数字转半角。 */
    private static String normalizeDigits(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\uFF10' && c <= '\uFF19') sb.append((char) ('0' + (c - '\uFF10')));
            else sb.append(c);
        }
        return sb.toString();
    }
}
