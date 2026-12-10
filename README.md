# Mochi Home Restore

แอป Android สำหรับสำรองและคืนค่าหน้า Home ของกล่อง ApplePie UFO โดยใช้ Accessibility ของ Android รุ่นนี้ทำงานกับ Launcher3 บนกล่อง ApplePie UFO รุ่น Android 16 ที่ใช้กับ MG IM6

## ทำอะไรได้บ้าง

- สำรองและคืนค่าทางลัดแบ่งจอ แถบล่าง และการ์ดของ Layout 2 และ 3
- แสดงภาพจำลองจาก JSON ของแต่ละชุด Backup และเปิดแก้ JSON ดิบหรือลบชุดที่บันทึกเองได้ กด **ดู** ที่แถวของชุดที่ต้องการ
- นำเข้าและส่งออกชุด Backup เป็น JSON หรือ ZIP

การ Backup จากหน้าจอและ Restore อาศัย UI ของ Launcher3 ให้ใช้งานตอนจอดรถและตรวจรายละเอียดของชุดก่อน Restore การเปิดหน้าดูรายละเอียด Backup อ่านค่าจากไฟล์ที่บันทึกไว้

## Build

ต้องใช้ Bash, JDK 17 ขึ้นไป, Python 3, Android SDK Platform 37 หรือ 37.x และ Build Tools 37.0.0

```bash
ANDROID_SDK_ROOT="$HOME/android-sdk" ./build.sh
```

ผลลัพธ์คือ `build/MochiHomeRestore-1.8-Irin-unsigned.apk` สำหรับติดตั้งต้องเซ็น APK ก่อนด้วย Android `apksigner` การอัปเดตทับแอปเดิมต้องเซ็นด้วยกุญแจเดิมของแอปนั้น

Package `com.neonet.mochi.homerestore` · minSdk 33 · targetSdk 37
