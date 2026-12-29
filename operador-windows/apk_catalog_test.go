package main

import (
    "archive/zip"
    "bytes"
    "encoding/json"
    "net/http"
    "net/http/httptest"
    "os"
    "path/filepath"
    "strings"
    "testing"
)

func TestInternalCatalogReleaseAndCleanup414(t *testing.T) {
    s,err:=newServer(filepath.Join(t.TempDir(),"dados.json"),8765);if err!=nil{t.Fatal(err)}
    const a="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    const b="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    keyA,keyB:=strings.Repeat("a",64),strings.Repeat("b",64)
    peerA,peerB:="192.168.0.41:1234","192.168.0.42:1234"
    heartbeat:=func(id,peer,version string)*httptest.ResponseRecorder{
        blob,_:=json.Marshal(map[string]interface{}{"id":id,"name":id[:4],"bridgeVersion":version})
        r:=httptest.NewRequest("POST","/api/device/heartbeat",bytes.NewReader(blob));r.RemoteAddr=peer
        r.Header.Set("Content-Type","application/json");r.Header.Set("X-Bridge-Token",s.db.Token)
        w:=httptest.NewRecorder();s.handle(w,r);return w
    }
    if w:=heartbeat(a,peerA,"4.2.3");w.Code!=200{t.Fatal(w.Body.String())}
    if w:=heartbeat(b,peerB,"4.2.3");w.Code!=200{t.Fatal(w.Body.String())}
    var apk bytes.Buffer
    z:=zip.NewWriter(&apk);f,_:=z.Create("AndroidManifest.xml");_,_=f.Write([]byte("fixture"))
    f,_=z.CreateHeader(&zip.FileHeader{Name:"payload",Method:zip.Store});_,_=f.Write(make([]byte,60000));_ = z.Close()
    req:=httptest.NewRequest("POST","/api/admin/apk/upload",bytes.NewReader(apk.Bytes()));req.RemoteAddr="127.0.0.1:1234"
    req.Header.Set("X-APK-Version","v4.2.4")
    w:=httptest.NewRecorder();s.handle(w,req);if w.Code!=200{t.Fatal(w.Body.String())}
    var pkg APKPackage
    if err:=json.Unmarshal(w.Body.Bytes(),&pkg);err!=nil{t.Fatal(err)}
    web:=s.webAdminHandler("fixture-password")
    device:=func(method,path,peer,key string,body interface{})*httptest.ResponseRecorder{
        var buf bytes.Buffer;if body!=nil{_ = json.NewEncoder(&buf).Encode(body)}
        r:=httptest.NewRequest(method,"https://central.local"+path,&buf);r.RemoteAddr=peer
        r.Header.Set("X-Bridge-Token",s.db.Token);r.Header.Set("X-Bridge-Device-Key",key)
        if body!=nil{r.Header.Set("Content-Type","application/json")}
        w:=httptest.NewRecorder();web.ServeHTTP(w,r);return w
    }
    get:=func(id,peer,key string)*httptest.ResponseRecorder{return device("GET","/api/device/apk/catalog?id="+id,peer,key,nil)}
    admin:=func(path string,body interface{},want int)*httptest.ResponseRecorder{
        w:=testAPI(t,s,"POST",path,"",body);if w.Code!=want{t.Fatalf("%s = %d want %d: %s",path,w.Code,want,w.Body.String())};return w
    }
    enroll:=func(id,peer,key string,want int){
        w:=device("POST","/api/device/apk/enroll",peer,key,map[string]string{"id":id});if w.Code!=want{t.Fatalf("enroll %d %s",w.Code,w.Body.String())}
    }
    if w:=get(a,peerA,keyA);w.Code!=403{t.Fatal("unenrolled key accepted")}
    enroll(a,peerA,keyA,200);enroll(b,peerB,keyB,200);enroll(a,peerA,keyB,403)
    if w:=get(a,peerA,keyA);w.Code!=200||strings.Contains(w.Body.String(),pkg.ID){t.Fatal("import visible before release",w.Body.String())}
    admin("/api/admin/apk/release",map[string]interface{}{"packageId":pkg.ID,"ids":[]string{a}},200)
    if w:=get(a,peerA,keyA);w.Code!=200||!strings.Contains(w.Body.String(),pkg.ID){t.Fatal("selected collector cannot see",w.Body.String())}
    if w:=get(b,peerB,keyB);w.Code!=200||strings.Contains(w.Body.String(),pkg.ID){t.Fatal("foreign collector sees release")}
    if w:=get(a,peerA,keyB);w.Code!=403{t.Fatal("wrong key accepted")}
    if w:=get(a,peerB,keyA);w.Code!=403{t.Fatal("wrong peer accepted")}
    if w:=testAPI(t,s,"GET","/api/device/apk/catalog?id="+a,s.db.Token,nil);w.Code!=403{t.Fatal("plain HTTP catalog allowed")}
    selectJob:=func(id,peer,key string,want int)Deployment{
        w:=device("POST","/api/device/apk/select",peer,key,map[string]string{"id":id,"packageId":pkg.ID})
        if w.Code!=want{t.Fatalf("select %d %s",w.Code,w.Body.String())}
        var j Deployment;_ = json.Unmarshal(w.Body.Bytes(),&j);return j
    }
    selectJob(b,peerB,keyB,403)
    job:=selectJob(a,peerA,keyA,200)
    if !job.Manual||job.DeviceID!=a{t.Fatal("invalid manual job")}
    if again:=selectJob(a,peerA,keyA,200);again.ID!=job.ID{t.Fatal("duplicate job")}
    var pulse struct{Deployment *Deployment `json:"deployment"`}
    _=json.Unmarshal(heartbeat(a,peerA,"4.2.3").Body.Bytes(),&pulse)
    if pulse.Deployment!=nil{t.Fatal("manual selection auto-installed")}
    url:="/api/device/apk?id="+a+"&job="+job.ID
    if w:=device("GET",url,peerA,keyA,nil);w.Code!=200||!bytes.Equal(w.Body.Bytes(),apk.Bytes()){t.Fatal("authorized APK download",w.Code)}
    if w:=device("GET",url,peerA,keyB,nil);w.Code!=403{t.Fatal("foreign secret downloads")}
    if w:=testAPI(t,s,"GET",url,s.db.Token,nil);w.Code!=403{t.Fatal("legacy HTTP bypass")}
    admin("/api/admin/apk/delete",map[string]string{"id":pkg.ID},409)
    admin("/api/admin/apk/history/clear",map[string]string{"id":""},200)
    if len(s.db.Deployments)!=1{t.Fatal("active history deleted")}
    admin("/api/admin/apk/release",map[string]interface{}{"packageId":pkg.ID,"hidden":true},200)
    if s.db.Deployments[0].Status!="cancelled"{t.Fatal("hidden manual job not revoked")}
    if w:=device("GET",url,peerA,keyA,nil);w.Code!=403{t.Fatal("revoked file downloadable")}
    admin("/api/admin/apk/history/clear",map[string]string{"id":""},200)
    if len(s.db.Deployments)!=0{t.Fatal("finished history not deleted")}
    admin("/api/admin/apk/delete",map[string]string{"id":pkg.ID},200)
    if len(s.db.Packages)!=0{t.Fatal("package still in DB")}
    if _,err:=os.Stat(s.apkPath(pkg.ID));!os.IsNotExist(err){t.Fatal("APK still on disk")}
    // No administrator routes may be used with only collector credentials.
    if w:=device("POST","/api/admin/apk/history/clear",peerA,keyA,map[string]string{"id":""});w.Code==http.StatusOK{t.Fatal("collector has admin access")}
}
