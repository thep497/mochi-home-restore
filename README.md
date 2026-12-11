# Mochi Home Restore

แอป Android สำหรับสำรองและคืนค่าหน้า Home ของกล่อง ApplePie UFO โดยใช้ Accessibility ของ Android รุ่นนี้ทำงานกับ Launcher3 บนกล่อง ApplePie UFO รุ่น Android 16 ที่ใช้กับ MG IM6

## ทำอะไรได้บ้าง

- สำรองและคืนค่าทางลัดแบ่งจอ แถบล่าง และการ์ดของ Layout 2 และ 3
- แสดงภาพจำลองจาก JSON ของแต่ละชุด Backup และเปิดแก้ JSON ดิบหรือลบชุดที่บันทึกเองได้ กด **ดู** ที่แถวของชุดที่ต้องการ
- นำเข้าและส่งออกชุด Backup เป็น JSON หรือ ZIP

การ Backup จากหน้าจอและ Restore อาศัย UI ของ Launcher3 ให้ใช้งานตอนจอดรถและตรวจรายละเอียดของชุดก่อน Restore การเปิดหน้าดูรายละเอียด Backup อ่านค่าจากไฟล์ที่บันทึกไว้

## เปิดซอร์สใน VS Code แบบ WSL Remote

บน Windows ให้เปิด VS Code พร้อมส่วนขยาย **WSL** และติดตั้ง **Language Support for Java by Red Hat** ในหน้าต่าง WSL จากนั้นเปิดโฟลเดอร์ที่มี `build.sh` และ `app/` เป็น workspace

ถ้าต้องการเปิดจาก PowerShell ให้เปลี่ยนพาธตัวอย่างเป็นตำแหน่งที่เก็บซอร์สจริง

```powershell
code --new-window --remote 'wsl+Ubuntu-22.04' '/mnt/d/projects/mochi-home-restore'
```

ตั้ง Project JDK เป็น Java 17 และเพิ่ม `android.jar` ของ Platform ที่ใช้ build ใน Java classpath สคริปต์ build สร้าง `R.java` จาก Android resources ระหว่างคอมไพล์

เมื่อให้ AI ช่วย build ให้ใช้โฟลเดอร์ที่มี `build.sh` เป็น working directory ใน WSL สำหรับเครื่องที่เก็บโปรเจกต์ใต้ `carbox` ให้ใช้ `carbox/homerestore/source`

## Build

ต้องใช้ Bash, JDK 17 ขึ้นไป, Python 3, Android SDK Platform 37 หรือ 37.x และ Build Tools 37.0.0

รันจากเทอร์มินัล WSL ในโฟลเดอร์ที่มี `build.sh` ถ้า workspace ของคุณมี Build Task ที่ตั้งไว้แล้ว ให้กด **`Ctrl+Shift+B`** เพื่อเรียกสคริปต์จาก VS Code ได้

```bash
ANDROID_SDK_ROOT="$HOME/android-sdk" ./build.sh
```

ผลลัพธ์คือ `build/MochiHomeRestore-1.8-Irin-unsigned.apk` สำหรับติดตั้งต้องเซ็น APK ก่อนด้วย Android `apksigner` การอัปเดตทับแอปเดิมต้องเซ็นด้วยกุญแจเดิมของแอปนั้น

Package `com.neonet.mochi.homerestore` · minSdk 33 · targetSdk 37
