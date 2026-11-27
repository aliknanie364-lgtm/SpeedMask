#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
echo 'هذا الجهاز لا يحتوي Android SDK وفق إعداد Termux السابق؛ لن يبدأ البناء المحلي حتى تثبيت SDK 35 وضبط ANDROID_HOME.'
echo 'Gradle 9.6 غير مناسب لهذا المشروع؛ المطلوب Gradle 8.9 وJDK 17.'
echo 'الطريقة الموصى بها: GitHub Actions كما هو موضح في README_AR.md.'
