"""V054 actual loopback GEO comparison with ordinary V016/V031 synthetic fixture.
No capture/provider, no mutation from comparison panel. Setup creates and rotates
only an isolated local fixture project; SQL helper uses existing guarded inserts.
"""
import hashlib,json,os,re,subprocess,time,uuid
from pathlib import Path
from urllib.parse import urlparse,urlencode,parse_qs
from playwright.sync_api import sync_playwright,expect,Error as PlaywrightError

if os.environ.get("ADOPS_SMOKE")!="fixture" or os.environ.get("ADOPS_GEO_MODEL_COMPARISON_UI_SMOKE")!="fixture" or os.environ.get("ADOPS_DEV_USERNAME")!="fixture-owner":
    raise SystemExit("Explicit isolated fixture opt-in required")
base=os.environ.get("ADOPS_SMOKE_WEB_URL","http://127.0.0.1:13000").rstrip("/")
origin=urlparse(base)
if not (origin.scheme=="http" and origin.hostname=="127.0.0.1" and origin.port and not(origin.path or origin.username or origin.password or origin.query or origin.fragment)):
    raise SystemExit("Loopback fixture only")
workspace="d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b"
version="2026-12-23-v1"
uuid_re=re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
project_name="UI-S6u-"+str(time.time_ns())
pair_value='["chatgpt","claude","openai-api","US",true]'
result_keys="comparisonRevision ruleId sampleId planId planSha256 resultSha256 comparisonSha256 configVersionId catalogVersionId bindingRevision sourceTrust declarationTrust declaredMetadataPresent windowStart windowEnd sampleCreatedAt plannedAt selection limitations verdict reason missingSources sides absoluteDifference complete authorizesMetricPass".split()
selector_keys="leftModel rightModel provider country webSearchEnabled utcDay metric".split()
side_keys="model selectedCountInDay eligibleCount ineligibleCount reportedPositiveCount observedRate refs".split()
ref_keys="importId normalizedSha256 observedAt fetchedAt reportedLabel".split()
metadata_keys="promptText language brandDictionary".split()
limit_keys="sampleCoverageKnown historicalBrandDomainVerified historicalPromptVersionVerified historicalLanguageVerified modelVersionVerified".split()
base_missing=["ACTUAL_MODEL_VERSION_VERIFICATION","HISTORICAL_BRAND_DOMAIN_VERIFICATION","HISTORICAL_LANGUAGE_VERIFICATION","HISTORICAL_PROMPT_VERSION_VERIFICATION","INDEPENDENT_ACQUISITION_CHANNEL_VERIFICATION","RECOMMENDATION_LABEL_EVIDENCE","REPRESENTATIVE_SAMPLE_COVERAGE"]
reason_extra={"GEO_COMPARISON_DECLARATIONS_REQUIRED":"GEO_COMPARISON_DECLARED_PROMPT_LANGUAGE_DICTIONARY","NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST":"BOTH_POSITIVE_UNEQUAL_REPORTED_LABEL_FRACTIONS"}
def seed_geo(p,cfg,actor):
    helper=Path(__file__).resolve().parent/"fixtures"/"s6u_geo_comparison.sql"
    ids={k:str(uuid.uuid4()) for k in ("sample_id","equal_sample_id","zero_sample_id","missing_sample_id")}
    cmd=["docker","compose","exec","-T","db","psql","-qAt","-U",os.environ.get("POSTGRES_USER","adops_dev"),"-d",os.environ.get("POSTGRES_DB","adops"),"-v","workspace="+workspace,"-v","project="+p,"-v","config="+cfg,"-v","owner="+actor,"-v","fixture_token=S6U_LOCAL_SYNTHETIC_ONLY"]
    for k,v in ids.items():cmd.extend(("-v",k+"="+v))
    cmd.extend(("-f","/dev/stdin"))
    completed=subprocess.run(cmd,input=helper.read_bytes(),capture_output=True,timeout=60)
    assert completed.returncode==0,"Synthetic V016/V031 normal-lifecycle fixture failed"
    assert completed.stdout.decode().strip().splitlines()[-4:]==list(ids.values()),"Fixture registered unexpected sample IDs"
    return ids

def selection(day,metric):
    return {"leftModel":"chatgpt","rightModel":"claude","provider":"openai-api","country":"US","webSearchEnabled":True,"utcDay":day,"metric":metric}
def query(sel):
    return urlencode([(k,str(sel[k]).lower() if isinstance(sel[k],bool) else sel[k]) for k in selector_keys])
def token(v):
    if v is None:return b"N"
    if isinstance(v,bool):v="1" if v else "0"
    b=str(v).encode("utf-8")
    return b"V"+str(len(b)).encode("ascii")+b":"+b
def nested(v,keys):
    return token("1")+b"".join(token(v[k]) for k in keys)
def comparison_sha(r,p):
    def serialize(k,v):
        if k=="declaredMetadataPresent":return nested(v,metadata_keys)
        if k=="selection":return nested(v,selector_keys)
        if k=="limitations":return nested(v,limit_keys)
        if k=="absoluteDifference":return token(None) if v is None else nested(v,["numerator","denominator"])
        if k=="missingSources":return token(len(v))+b"".join(token(x) for x in v)
        if k=="sides":
            b=token(len(v))
            for side in v:
                b+=token("1")
                for f in side_keys:
                    if f=="observedRate":b+=nested(side[f],["numerator","denominator"])
                    elif f=="refs":b+=token(len(side[f]))+b"".join(nested(x,ref_keys) for x in side[f])
                    else:b+=token(side[f])
            return b
        return token(v)
    raw=token("elmo-local-observed-model-comparison-proof-v1")+token(workspace)+token(p)+b"".join(serialize(k,r[k]) for k in result_keys if k!="comparisonSha256")
    return hashlib.sha256(raw).hexdigest()

def validate_result(r,detail,sel,p,reason):
    assert set(r)==set(result_keys) and len(r)==26 and r["comparisonRevision"]=="elmo-local-observed-model-comparison-v1" and r["ruleId"]=="N-49"
    src=detail["result"];binding=src["binding"]
    for k in ("sampleId","planId","planSha256","resultSha256"):assert r[k]==detail[k]
    for k in ("configVersionId","catalogVersionId","bindingRevision"):assert r[k]==binding[k]
    assert r["sampleCreatedAt"]==detail["createdAt"] and r["plannedAt"]==src["plannedAt"] and r["windowStart"]==src["windowStart"] and r["windowEnd"]==src["windowEnd"]
    assert binding["workspaceId"]==workspace and binding["projectId"]==p and r["selection"]==sel
    assert r["sourceTrust"]=="STORED_GEO_SAMPLE_ONLY" and r["declarationTrust"]=="OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED"
    assert r["limitations"]=={k:False for k in limit_keys} and r["complete"] is False and r["authorizesMetricPass"] is False
    d=src["declarations"];assert r["declaredMetadataPresent"]=={"promptText":d["declaredPromptTextSha256"] is not None,"language":d["declaredLanguage"] is not None,"brandDictionary":d["declaredBrandDictionarySha256"] is not None}
    assert r["reason"]==reason and r["comparisonSha256"]==comparison_sha(r,p)
    positive=reason=="RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE"
    assert r["missingSources"]==sorted(base_missing+([] if positive else [reason_extra[reason]]))
    assert r["verdict"]==("PARTIAL" if positive else "NO_DATA")
    if positive:
        assert len(r["sides"])==2 and r["absoluteDifference"]=={"numerator":2,"denominator":8}
        flag="reportedBrandMentioned" if sel["metric"]=="REPORTED_BRAND_MENTION" else "withOwnDomainCitation"
        for side,model,expected in zip(r["sides"],("chatgpt","claude"),((3,2,1,1),(4,4,0,3))):
            assert set(side)==set(side_keys) and side["model"]==model
            assert tuple(side[k] for k in ("selectedCountInDay","eligibleCount","ineligibleCount","reportedPositiveCount"))==expected
            assert side["observedRate"]=={"numerator":expected[3],"denominator":expected[1]}
            cell=next(c for c in src["cells"] if c["key"]=={"model":model,"provider":sel["provider"],"country":sel["country"],"webSearchEnabled":sel["webSearchEnabled"]})
            refs=[{**{k:x[k] for k in ref_keys[:-1]},"reportedLabel":x[flag]} for x in cell["selected"] if x["eligible"] and x["observedAt"][:10]==sel["utcDay"]]
            assert side["refs"]==refs and len(refs)==expected[1]
    else:assert r["sides"]==[] and r["absoluteDifference"] is None
    raw=json.dumps(r)
    for forbidden in ('"providerRunId"','"providerOrganizationId"','"providerBrandId"','"providerPromptId"','"expectedDomainSha256"','"declaredPromptTextSha256"','"declaredBrandDictionarySha256"','"declaredLanguage"','"connectorId"','"actor"','"answerSha256"','"answerChars"','"score"','"quality"','"winner"','https://','SECRET_ANSWER'):
        assert forbidden not in raw,"Comparison leaked forbidden output"

with sync_playwright() as pw:
    executable=os.environ.get("ADOPS_CHROMIUM")
    browser=pw.chromium.launch(**({"executable_path":executable} if executable else {}),timeout=20000)
    try:
        context=browser.new_context(viewport={"width":1440,"height":900},accept_downloads=True,service_workers="block")
        blocked,reads,comparisons,mutations=[],[],[],[]
        cfg_path=None;setup=True;allowed_compare=None;viewer=False
        def local_only(route):
            req=route.request;u=urlparse(req.url)
            if (u.scheme,u.hostname,u.port)!=(origin.scheme,origin.hostname,origin.port):
                blocked.append("non-loopback origin");route.abort();return
            if viewer and req.method=="GET" and u.path=="/api/v1/workspaces":
                response=route.fetch(max_redirects=0);assert response.status==200;body=response.json()
                for item in body["items"]:
                    if item["id"]==workspace:item["role"]="VIEWER"
                route.fulfill(response=response,json=body);return
            if req.method=="GET":
                if u.path.startswith("/api/v1/"):reads.append(u.path)
                if "/geo-sample-plans/" in u.path or "/geo-sample-candidates" in u.path or "/elmo-imports/" in u.path:
                    blocked.append("unexpected owner-only or source read");route.abort();return
                if "/model-comparison/" in u.path:
                    assert allowed_compare==(u.path,u.query),"Comparison requested before explicit user action or selector mismatch"
                    comparisons.append((u.path,u.query))
                route.continue_();return
            if req.method=="POST" and (u.path=="/login" or setup and u.path in ("/api/v1/projects",cfg_path)):
                mutations.append(u.path);route.continue_();return
            blocked.append("unexpected mutation");route.abort()
        context.route("**/*",local_only);page=context.new_page()
        page.goto(base+"/",wait_until="domcontentloaded");page.get_by_role("link",name="Войти",exact=True).click()
        page.locator("input[name=username]").fill("fixture-owner");page.locator("input[name=password]").fill(os.environ["ADOPS_DEV_PASSWORD"]);page.locator("button[type=submit]").click()
        expect(page.get_by_text("Версия каталога: "+version,exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(value=workspace)
        page.get_by_label("Название",exact=True).fill(project_name);page.get_by_label("Адрес сайта",exact=True).fill("https://example.com/")
        page.get_by_role("button",name="Создать проект",exact=True).click();expect(page.get_by_role("heading",name=project_name,exact=True)).to_be_visible(timeout=20000)
        project_select=page.get_by_role("combobox",name="Проект",exact=True)
        option=project_select.locator("option").filter(has_text=re.compile(r"^"+re.escape(project_name)+r" · версия 1$"))
        expect(option).to_have_count(1);p=option.get_attribute("value");assert p and uuid_re.fullmatch(p)
        prefix="/api/v1/projects/"+p;cfg_path=prefix+"/config-versions"
        def read(endpoint,ws=workspace,status=200):
            response=page.request.get(base+endpoint,headers={"Accept":"application/json","X-Workspace-Id":ws},max_redirects=0,timeout=20000)
            assert response.status==status,"Unexpected fixture read status"
            if "/model-comparison/" in endpoint:
                assert "no-store" in response.headers.get("cache-control","") and response.headers.get("referrer-policy")=="no-referrer"
            return response.json()
        actor=read("/api/v1/me")["username"];assert actor=="fixture-owner"
        cfg=read(prefix)["configVersionId"];assert read(prefix+"/geo-samples")=={"items":[],"total":0}
        ids=seed_geo(p,cfg,actor);history=read(prefix+"/geo-samples");assert history["total"]==4 and {x["sampleId"] for x in history["items"]}==set(ids.values())
        details={k:read(prefix+"/geo-samples/"+v) for k,v in ids.items()}
        day=details["sample_id"]["result"]["windowStart"][:10]
        assert all(d["result"]["windowStart"][:10]==day and d["result"]["binding"]["configVersionId"]==cfg for d in details.values())
        assert not comparisons
        panel=page.get_by_role("region",name="Сравнение заявленных моделей GEO N-49",exact=True)
        opener=panel.get_by_role("button",name="Открыть GEO-сравнение",exact=True)
        sample=panel.get_by_label("GEO-выборка для сравнения",exact=True)
        open_sample=panel.get_by_role("button",name="Открыть выбранную GEO-выборку",exact=True)
        pair=panel.get_by_label("Пара заявленных моделей",exact=True)
        day_field=panel.get_by_label("Полный UTC-день",exact=True)
        metric_field=panel.get_by_label("Метрика заявленной метки",exact=True)
        compare_button=panel.get_by_role("button",name="Сравнить сохранённые наблюдения N-49",exact=True)
        result=panel.get_by_role("region",name="Результат сохранённого сравнения GEO N-49",exact=True)
        def reopen():
            deadline=time.monotonic()+30
            while not sample.is_visible() and time.monotonic()<deadline:
                if opener.is_visible():
                    try:opener.click(timeout=1000)
                    except PlaywrightError:pass
                page.wait_for_timeout(100)
            expect(sample).to_be_visible(timeout=1000);expect(project_select).to_have_value(p)
        def select_and_compare(key,metric,reason):
            sid=ids[key];before=len(comparisons);sample_path=prefix+"/geo-samples/"+sid
            n=len([x for x in reads if x==sample_path]);sample.select_option(sid)
            expect(result).to_have_count(0);assert len(comparisons)==before and len([x for x in reads if x==sample_path])==n
            with page.expect_response(lambda r:r.url==base+sample_path and r.request.method=="GET",timeout=30000) as detail_response:open_sample.click()
            assert detail_response.value.status==200 and detail_response.value.json()==details[key]
            src=details[key]["result"];selected_cfg=src["binding"]["configVersionId"]
            historical=" (историческая)" if selected_cfg!=(cfg if setup else new_cfg) else ""
            expect(panel.get_by_text(f"Закреплённая GEO-выборка проверена: {sid}. Заявленное окно UTC {src['windowStart']} — {src['windowEnd']}. Конфигурация {selected_cfg}{historical}.",exact=True)).to_be_visible(timeout=20000)
            expect(pair).to_have_value("");expect(day_field).to_have_value("");expect(metric_field).to_have_value("");expect(compare_button).to_be_disabled()
            pair.select_option(pair_value);day_field.select_option(day);metric_field.select_option(metric);expect(compare_button).to_be_enabled()
            assert len(comparisons)==before
            return sid,selection(day,metric),reason
        def perform_compare(sid,sel,reason):
            global allowed_compare
            path=prefix+"/geo-samples/"+sid+"/model-comparison/v1"
            allowed_compare=(path,query(sel));n=len(comparisons)
            with page.expect_response(lambda r:r.url==base+path+"?"+query(sel) and r.request.method=="GET",timeout=30000) as response:compare_button.click()
            assert response.value.status==200
            assert "no-store" in response.value.headers.get("cache-control","") and response.value.headers.get("referrer-policy")=="no-referrer"
            allowed_compare=None;assert len(comparisons)==n+1;data=response.value.json()
            detail=details[next(k for k,v in ids.items() if v==sid)];validate_result(data,detail,sel,p,reason)
            expect(result).to_be_visible(timeout=20000)
            visible=panel.inner_text();binding=detail["result"]["binding"]
            forbidden_values=[binding[k] for k in ("providerOrganizationId","providerBrandId","providerPromptId","expectedDomainSha256","connectorId")]
            forbidden_values += [x["providerRunId"] for cell in detail["result"]["cells"] for x in cell["selected"]]
            assert all(x not in visible for x in forbidden_values),"New comparison panel exposed original private provider identifiers"
            if data["verdict"]=="PARTIAL":
                left=result.get_by_label("Заявленная модель chatgpt",exact=True);right=result.get_by_label("Заявленная модель claude",exact=True)
                expect(left.get_by_text("Выбрано в день: 3; подходящих: 2; неподходящих: 1.",exact=True)).to_be_visible()
                expect(left.get_by_text("Заявленная положительная метка: 1; наблюдаемая доля: 1/2.",exact=True)).to_be_visible()
                expect(right.get_by_text("Заявленная положительная метка: 3; наблюдаемая доля: 3/4.",exact=True)).to_be_visible()
                expect(result.get_by_text("Абсолютное различие наблюдаемых долей: 2/8. Не направление или оценка модели.",exact=True)).to_be_visible()
            else:
                expect(result.get_by_text("Нет данных (NO_DATA)",exact=False)).to_be_visible()
                expect(result.get_by_text("Нет подходящего набора для этого консервативного сравнения; это не негативный вывод о моделях и не доказательство отсутствия отличий.",exact=True)).to_be_visible()
                expect(result.get_by_label("Заявленная модель chatgpt",exact=True)).to_have_count(0)
            return data,path
        reopen();expect(sample).to_have_value("");expect(open_sample).to_be_disabled();expect(result).to_have_count(0)
        assert not comparisons
        positive,path=perform_compare(*select_and_compare("sample_id","REPORTED_BRAND_MENTION","RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE"))
        assert perform_compare(*select_and_compare("equal_sample_id","REPORTED_BRAND_MENTION","NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST"))[0]["sides"]==[]
        assert perform_compare(*select_and_compare("zero_sample_id","REPORTED_BRAND_MENTION","NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST"))[0]["sides"]==[]
        assert perform_compare(*select_and_compare("missing_sample_id","REPORTED_BRAND_MENTION","GEO_COMPARISON_DECLARATIONS_REQUIRED"))[0]["sides"]==[]
        # Rotate only fixture project page limit. Original sample/result remain unchanged.
        page.get_by_role("button",name="Создать новую версию настроек",exact=True).click()
        pages=page.get_by_label("Лимит страниц",exact=True);old=pages.input_value();pages.fill("125" if old!="125" else "126")
        page.get_by_role("button",name="Сохранить новую версию",exact=True).click();expect(page.get_by_text(re.compile("^Версия настроек №2 ·"))).to_be_visible(timeout=20000)
        new_cfg=read(prefix)["configVersionId"];assert new_cfg!=cfg;setup=False
        reopen();expect(sample).to_have_value("")
        again,_=perform_compare(*select_and_compare("sample_id","REPORTED_BRAND_MENTION","RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE"))
        assert again==positive and again["configVersionId"]==cfg and read(prefix+"/geo-samples")==history
        # Same selected pair/day but separately explicit second metric.
        metric_field.select_option("REPORTED_OWN_DOMAIN_CITATION");expect(result).to_have_count(0)
        citation,_=perform_compare(ids["sample_id"],selection(day,"REPORTED_OWN_DOMAIN_CITATION"),"RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE")
        assert citation["comparisonSha256"]!=positive["comparisonSha256"]
        # Real local API rejects foreign workspace and duplicate raw selector.
        selector_query=query(selection(day,"REPORTED_BRAND_MENTION"))
        foreign=page.request.get(base+path+"?"+selector_query,headers={"Accept":"application/json","X-Workspace-Id":str(uuid.uuid4())},max_redirects=0,timeout=20000)
        assert foreign.status in (403,404)
        invalid=read(path+"?"+selector_query+"&leftModel=SECRET_REJECTED_SELECTOR",status=400)
        assert invalid=={"type":"about:blank","title":"Bad Request","status":400,"detail":"Stored GEO comparison unavailable or rejected","code":"INVALID_GEO_COMPARISON_SELECTION","instance":"/api/v1/geo-model-comparison/v1"}
        # Existing UI9 snapshot remains original sample only; explicit comparison not attached.
        dashboard=page.get_by_role("region",name="Сводный аудит",exact=True);dashboard.get_by_role("button",name="Открыть сводный аудит",exact=True).click()
        geo=dashboard.locator("#summary-geo");expect(geo).to_have_value("");geo.select_option(ids["sample_id"])
        n=len(comparisons);dashboard.get_by_role("button",name="Собрать сводку из выбранных данных",exact=True).click()
        expect(dashboard.get_by_role("region",name="Собранная сводка аудита",exact=True)).to_be_visible(timeout=30000)
        with page.expect_download(timeout=20000) as download:dashboard.get_by_role("button",name="Скачать JSON-снимок сводного аудита",exact=True).click()
        saved=download.value.path();assert saved is not None;dump=json.loads(saved.read_text())
        assert dump["schemaVersion"]=="adops-dashboard-v9" and dump["geo"]["metric"]["ruleId"]=="M-V1" and "comparisonRevision" not in json.dumps(dump) and len(comparisons)==n
        assert dump["geo"]["sampleId"]==ids["sample_id"] and dump["geo"]["resultSha256"]==details["sample_id"]["resultSha256"]
        # Viewer UI projection only: successful comparison still uses actual local API; restricted role tested separately in PG.
        viewer=True;page.reload(wait_until="domcontentloaded");expect(page.get_by_text("Версия каталога: "+version,exact=True)).to_be_visible(timeout=20000)
        page.get_by_role("combobox",name="Рабочая область",exact=True).select_option(workspace);page.get_by_role("combobox",name="Проект",exact=True).select_option(p)
        reopen();viewer_result,_=perform_compare(*select_and_compare("sample_id","REPORTED_BRAND_MENTION","RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE"));assert viewer_result==positive
        assert read(prefix+"/geo-samples")==history
        assert not blocked and len(comparisons)==7 and mutations==["/login","/api/v1/projects",cfg_path]
        cap=read("/api/v1/catalog/versions/current/evaluation-paths/v2")
        assert cap["supportedEvaluationPathCount"]==101 and cap["storedGeoSample"]["ruleIds"]==["M-V1","N-49"] and cap["storedGeoSample"]["revision"]=="elmo-local-observed-sample-v2"
        assert read("/api/v1/catalog/versions/current/evaluation-paths")["supportedEvaluationPathCount"]==62
        print("Browser S6u actual local frozen saved GEO comparison, positive unequal reported labels and genuine NO_DATA, historical config rollover, masked old UI9 export; viewer projection mocked only; no provider/model/target acquisition.")
    finally:browser.close()
