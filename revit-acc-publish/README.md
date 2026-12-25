# revit-acc-publish

زرارين في Revit (عن طريق pyRevit):

1. **Export**: يطلّع الشيتات PDF وDWG، والموديل IFC وNWC، بأسماء ماشية على نظام التسمية.
2. **Publish**: ينسخ كل ملف لفولدره على سيرفر الشركة، ولفولدره في ACC عن طريق Desktop Connector.
   - بيوريك الخطة الأول، ومش بينسخ حاجة غير لما توافق.
   - **تسليمة كاملة**: كل الملفات. **تعديل صغير**: تختار ملفات بعينها.
   - الملف اللي مااتغيرش من آخر رفعة مش بيترفع تاني.
   - في الآخر بيطلع تقرير CSV يتفتح في Excel، وينفع يبقى الميتا داتا شيت.

مش محتاج أدمن ولا APS. Desktop Connector بيرفع أي ملف يتحط في فولدره،
ولو الملف بنفس اسم ملف موجود بيتحسب فيرجن جديدة (V2، V3…).

## التسطيب (مرة واحدة)
1. سطّب [pyRevit](https://github.com/pyrevitlabs/pyRevit/releases).
2. نزّل الريبو ده على اللاب.
3. انسخ `config.example.json` باسم `config.json` وعدّل المسارات فيه (الشرح تحت).
4. في Revit: pyRevit ← Settings ← Custom Extension Directories، ضيف فولدر الريبو، وبعدين Reload.
   هيظهر تاب اسمه **RevitACC**.

## config.json
| المفتاح | معناه |
|---|---|
| `naming.pattern` | شكل اسم الملف. المثال: `PRJ-ARC-DWG-001-R02` |
| `formats` | كل امتداد بيروح فولدر اسمه إيه (pdf → PDF، dwg → CAD…) |
| `export_folder` | الفولدر اللي Export بيطلّع فيه، وكل مرة بيعمل فولدر جوّاه بالتاريخ |
| `server.root` و`server.folder` | مكان السيرفر، والفولدرات جوّاه، زي `{discipline}/{fmt_folder}` |
| `server.overwrite` | `false` يعني لو ملف بنفس الاسم موجود ومحتواه مختلف، القديم ما يتغيرش |
| `acc.root` | فولدر المشروع جوه Desktop Connector، ولحد `Project Files` |
| `acc.file_name` | `{stem}{dotext}` يعني نفس الاسم. لو عاوز الريفيجن الجديدة تبقى فيرجن على نفس الملف في ACC شيل الريفيجن من الاسم: `{project}-{discipline}-{type}-{number}{dotext}` |
| `acc.create_folders` | `false` يعني لو فولدر ACC مش موجود، يطلع خطأ ويتساب الملف. كده غلطة في الاسم ما تعملش فولدرات غلط على ACC |
| `revit.sheet_name` | اسم الشيت من بيانات Revit: `{ProjectNumber}` `{SheetNumber}` `{SheetName}` `{Revision}` وأي باراميتر تضيفه في `sheet_params` |
| `revit.model_name` | اسم ملف IFC وNWC، والريفيجن بيتسأل عليها وقت الإكسبورت |
| `revit.dwg_setup` | اسم DWG export setup محفوظ في المشروع (اختياري) |

## من غير Revit
```
python publish_cli.py            # يوريك الخطة بس
python publish_cli.py --go       # ينسخ فعلاً
python publish_cli.py --only A.pdf B.dwg --go
```

## اختبارات
```
python -m unittest discover tests
```

## ملاحظات
- PDF من Revit محتاج إصدار 2022 أو أحدث.
- NWC محتاج Navisworks Exporter متسطب لـ Revit.
- بعد Publish استنى Desktop Connector يخلص الرفع، وبعدين اعمل الريفيو في ACC.
