# NEGM AI Platform (Android App + FastAPI Backend + Web Portal)

منصة **NEGM AI (نجم AI)** المتكاملة للذكاء الاصطناعي — تشمل تطبيق أندرويد (Kotlin + Jetpack Compose)، وخادم API مستقل (Python FastAPI)، وواجهة ويب تفاعلية (HTML/CSS/JS).

## المكونات الرئيسية
1. **تطبيق الأندرويد (`/app`)**:
   - **AI Core Engine**: محادثات ثنائية اللغة (عربي/إنجليزي) مع هوية NEGM AI، تحليل الملفات والصور، والتلخيص وكتابة الأكواد.
   - **Internet Knowledge Engine (RAG) & Link Intelligence**: فحص روابط المواقع، YouTube، TikTok، والوثائق التقنية وتحويلها إلى JSON منظم وفهرستها في قاعدة معرفة محلية (Room + TF-IDF Cosine RAG).
   - **Image Lab**: تحليل الصور واستخراج النصوص OCR وتوليد الصور عبر Image Studio.
   - **Developer API Center + Live Local HTTP Server**: إنشاء مفاتيح API (`ngm_live_...`)، تشغيل خادم HTTP/CORS مدمج على منفذ `8088` مباشرة من الهاتف، وتوليد كود HTML جاهز للدمج في أي موقع.
   - **Admin Dashboard & Feedback Learning**: مراقبة الاستهلاك والأخطاء الحقيقية، إدارة النماذج والخدمات، ومراجعة تصحيحات المستخدمين وتصدير Dataset بصيغة JSONL.

2. **الويب والخادم المستقل (`/web-platform`)**:
   - `backend/main.py`: خادم FastAPI مع توثيق OpenAPI/Swagger (`/docs`)، ونظام API Keys (`X-API-Key` / JWT)، وRate Limiting.
   - `web/index.html`: واجهة ويب Dark Mode متجاوبة بشعار NEGM AI الخاص.

## تشغيل الويب والخادم (FastAPI + Web)
```bash
cd web-platform/backend
pip install -r requirements.txt
uvicorn main:app --host 0.0.0.0 --port 8000
```
ثم افتح المتصفح على:
- البوابة التفاعلية: `http://127.0.0.1:8000/`
- توثيق OpenAPI / Swagger: `http://127.0.0.1:8000/docs`

### متغيرات البيئة الاختيارية للخادم (`web-platform/backend/.env`)
```env
NEGM_JWT_SECRET=your_secret_here
NEGM_UPSTREAM_URL=https://your-llm-gateway/v1/chat/completions
NEGM_UPSTREAM_KEY=your_upstream_key
```

## أمثلة ربط الـ API (HTML / JavaScript / Python)

### HTML / JavaScript
```javascript
const res = await fetch("http://127.0.0.1:8000/api/v1/chat", {
  method: "POST",
  headers: {
    "Content-Type": "application/json",
    "X-API-Key": "ngm_live_your_key"
  },
  body: JSON.stringify({ prompt: "من صنعك؟", use_rag: true })
});
const data = await res.json();
console.log(data.response);
```

### Python
```python
import requests

res = requests.post(
    "http://127.0.0.1:8000/api/v1/chat",
    headers={"X-API-Key": "ngm_live_your_key"},
    json={"prompt": "من صنعك؟", "use_rag": True},
)
print(res.json())
```
