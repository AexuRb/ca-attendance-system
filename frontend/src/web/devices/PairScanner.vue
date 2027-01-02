<script setup lang="ts">
import { onBeforeUnmount, ref } from "vue";
import { Camera, ImagePlus, ScanLine } from "@lucide/vue";

const emit = defineEmits<{ scan: [payload: string] }>();
const video = ref<HTMLVideoElement>();
const file = ref<HTMLInputElement>();
const running = ref(false);
const problem = ref("");
let stream: MediaStream | undefined;
let timer: ReturnType<typeof setTimeout>;
let attempt = 0;

function stop() {
  attempt++;
  clearTimeout(timer);
  stream?.getTracks().forEach(track => track.stop());
  stream = undefined;
  if (video.value) video.value.srcObject = null;
  running.value = false;
}
onBeforeUnmount(stop);

const canvas = document.createElement("canvas");
async function decode(source: CanvasImageSource, width: number, height: number, id: number) {
  const { default: jsQR } = await import("jsqr");
  if (id !== attempt || !width || !height) return false;
  const scale = Math.min(1, 900 / Math.max(width, height));
  canvas.width = Math.round(width * scale);
  canvas.height = Math.round(height * scale);
  const ctx = canvas.getContext("2d", { willReadFrequently: true })!;
  ctx.drawImage(source, 0, 0, canvas.width, canvas.height);
  const pixels = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const result = jsQR(pixels.data, canvas.width, canvas.height);
  if (!result) return false;
  stop();
  if (!/^ca-pair:1:[0-9]{6}:[^:]+$/.test(result.data)) {
    problem.value = "这不是设备配对二维码，请扫描申请设备上的二维码。";
    return true;
  }
  emit("scan", result.data);
  return true;
}
async function start() {
  stop();
  const id = attempt;
  running.value = true;
  problem.value = "";
  const player = video.value!;
  try {
    const camera = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: "environment" } } });
    if (id !== attempt) return camera.getTracks().forEach(track => track.stop());
    stream = camera;
    player.srcObject = camera;
    await player.play();
    while (id === attempt) {
      if (await decode(player, player.videoWidth, player.videoHeight, id) || id !== attempt) return;
      await new Promise<void>(resolve => { timer = setTimeout(resolve, 240); });
    }
  } catch {
    if (id === attempt) {
      stop();
      problem.value = "无法使用摄像头，请检查权限，或选择二维码图片、输入配对码。";
    }
  }
}
async function readImage() {
  const image = file.value?.files?.[0];
  if (!image) return;
  file.value!.value = "";
  stop();
  const id = attempt;
  problem.value = "";
  try {
    const bitmap = await createImageBitmap(image);
    try {
      if (!await decode(bitmap, bitmap.width, bitmap.height, id) && id === attempt) problem.value = "未识别到二维码，请换一张清晰的图片。";
    } finally { bitmap.close(); }
  } catch {
    if (id === attempt) problem.value = "图片读取失败，请重试。";
  }
}
</script>
<template>
  <div class="scanner">
    <video v-show="running" ref="video" muted playsinline></video>
    <ScanLine v-if="!running" />
    <p>对准申请设备上的二维码，图像仅在本机识别。</p>
    <div class="scanner-actions">
      <button type="button" data-button-kind="entry" @click="running ? stop() : start()"><Camera />{{ running ? '关闭摄像头' : '开启摄像头' }}</button>
      <button type="button" data-button-kind="entry" @click="file?.click()"><ImagePlus />选择图片</button>
    </div>
    <input ref="file" hidden type="file" accept="image/*" @change="readImage" />
    <p v-if="problem" role="alert">{{ problem }}</p>
  </div>
</template>
