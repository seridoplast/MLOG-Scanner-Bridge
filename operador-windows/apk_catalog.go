package main

import (
    "crypto/sha256"
    "crypto/subtle"
    "encoding/hex"
    "net"
    "net/http"
    "os"
    "sort"
    "time"
)

// A package without an explicit policy is private, including imports from older Central versions.
type APKReleasePolicy struct {
    All bool `json:"all"`
    IDs []string `json:"ids,omitempty"`
}

func terminalDeployment(status string) bool {
    return status == "installed" || status == "cancelled" || status == "rejected"
}
func privateCollectorPeer(r *http.Request) bool {
    host, _, err := net.SplitHostPort(r.RemoteAddr)
    if err != nil { return false }
    ip := net.ParseIP(host)
    return ip != nil && (ip.IsPrivate() || ip.IsLoopback())
}
func (s *Server) releaseAllowsLocked(pkg, id string) bool {
    policy, ok := s.db.APKReleases[pkg]
    return ok && (policy.All || contains(policy.IDs, id))
}
func (s *Server) findPackageLocked(id string) (APKPackage, bool) {
    for _, p := range s.db.Packages { if p.ID == id { return p, true } }
    return APKPackage{}, false
}
func (s *Server) catalogDeviceLocked(r *http.Request, id string) (Device, bool) {
    d, ok := s.devices[id]
    peer, _, _ := net.SplitHostPort(r.RemoteAddr)
    // The enrolled ID and current address must match the recent heartbeat.
    // A DHCP change is picked up by the existing heartbeat before the next query.
    return d, ok && validDeviceID(id) && net.ParseIP(peer) != nil && net.ParseIP(peer).Equal(net.ParseIP(d.IP))
}
// A per-device secret is enrolled once over pinned HTTPS. Only its hash is stored.
// Before enrollment the legacy LAN token + registered ID/address is the bootstrap identity.
func updateKeyHash(r *http.Request) string {
    key:=r.Header.Get("X-Bridge-Device-Key")
    if len(key)!=64 || !isHex(key){return ""}
    h:=sha256.Sum256([]byte(key));return hex.EncodeToString(h[:])
}
func (s *Server) updateKeyAuthorizedLocked(r *http.Request,id string) bool {
    expected:=s.db.APKDeviceKeys[id];actual:=updateKeyHash(r)
    return r.TLS!=nil && expected!="" && actual!="" && subtle.ConstantTimeCompare([]byte(expected),[]byte(actual))==1
}
// Legacy job delivery is kept solely to migrate already-installed Bridges. Once
// a key is bound, even a legacy HTTP job request cannot bypass HTTPS identity.
func (s *Server) jobCredentialLocked(r *http.Request,id string) bool{
    if s.db.APKDeviceKeys[id]!=""{
        _,ok:=s.catalogDeviceLocked(r,id)
        return ok&&s.updateKeyAuthorizedLocked(r,id)
    }
    if r.TLS!=nil{return false}
    d,known:=s.devices[id]
    return known && versionNumber(d.BridgeVersion)<40203
}
func (s *Server) apkCatalogHandle(w http.ResponseWriter, r *http.Request) {
    path := r.URL.Path
    if path == "/api/device/apk/catalog" || path == "/api/device/apk/select" || path == "/api/device/apk/enroll" {
        if r.TLS == nil || r.Header.Get("Origin") != "" || !privateCollectorPeer(r) { fail(w,403,"Atualizações apenas via HTTPS na rede local"); return }
        if !s.authorized(w,r) { return }
    } else if !s.admin(w,r) { return }
    switch path {
    case "/api/device/apk/enroll":
        if r.Method!="POST"{fail(w,405,"metodo");return}
        var in struct{ID string `json:"id"`}
        if !readJSON(w,r,&in){return}
        s.Lock();defer s.Unlock()
        d,ok:=s.catalogDeviceLocked(r,in.ID)
        if !ok||versionNumber(d.BridgeVersion)<40203{fail(w,403,"Coletor não identificado; aguarde sincronização");return}
        hash:=updateKeyHash(r)
        if hash==""{fail(w,400,"Chave individual inválida");return}
        if previous:=s.db.APKDeviceKeys[in.ID];previous!=""{
            if subtle.ConstantTimeCompare([]byte(previous),[]byte(hash))!=1{fail(w,403,"Chave individual não corresponde ao cadastro");return}
            reply(w,200,map[string]bool{"ok":true});return
        }
        if s.db.APKDeviceKeys==nil{s.db.APKDeviceKeys=map[string]string{}}
        s.db.APKDeviceKeys[in.ID]=hash
        if err:=s.save();err!=nil{delete(s.db.APKDeviceKeys,in.ID);fail(w,500,err.Error());return}
        reply(w,200,map[string]bool{"ok":true})
    case "/api/device/apk/catalog":
        if r.Method != "GET" { fail(w,405,"metodo"); return }
        s.Lock(); defer s.Unlock()
        id := r.URL.Query().Get("id")
        d, ok := s.catalogDeviceLocked(r,id)
        if !ok { fail(w,403,"Coletor não identificado; aguarde sincronização"); return }
        if !s.updateKeyAuthorizedLocked(r,id){fail(w,403,"Chave individual não autorizada");return}
        available := []APKPackage{}
        for _, p := range s.db.Packages {
            if s.releaseAllowsLocked(p.ID,id) && versionNumber(d.BridgeVersion) >= 0 && versionNumber(p.Tag) > versionNumber(d.BridgeVersion) {
                if info, err := os.Stat(s.apkPath(p.ID)); err == nil && info.Mode().IsRegular() && info.Size() == p.Size { available = append(available, p) }
            }
        }
        sort.Slice(available,func(i,j int)bool{return versionNumber(available[i].Tag)>versionNumber(available[j].Tag)})
        reply(w,200,map[string]interface{}{"packages":available})
    case "/api/device/apk/select":
        if r.Method != "POST" { fail(w,405,"metodo"); return }
        var in struct { ID string `json:"id"`; PackageID string `json:"packageId"` }
        if !readJSON(w,r,&in){return}
        s.Lock(); defer s.Unlock()
        d, ok := s.catalogDeviceLocked(r,in.ID)
        if !ok { fail(w,403,"Coletor não identificado; aguarde sincronização"); return }
        if !s.updateKeyAuthorizedLocked(r,in.ID){fail(w,403,"Chave individual não autorizada");return}
        pkg, ok := s.findPackageLocked(in.PackageID)
        if !ok || !s.releaseAllowsLocked(in.PackageID,in.ID) { fail(w,403,"Versão não liberada"); return }
        if versionNumber(d.BridgeVersion)<0 || versionNumber(pkg.Tag)<=versionNumber(d.BridgeVersion) { fail(w,409,"Versão já instalada ou anterior"); return }
        if info, err := os.Stat(s.apkPath(pkg.ID)); err != nil || !info.Mode().IsRegular() || info.Size()!=pkg.Size { fail(w,404,"APK indisponível"); return }
        old := append([]Deployment(nil),s.db.Deployments...)
        for _, j := range s.db.Deployments {
            if j.DeviceID!=in.ID || terminalDeployment(j.Status) {continue}
            if j.Manual && j.PackageID==pkg.ID && j.Status!="installing" {reply(w,200,j);return}
            if !j.Manual || j.Status=="installing" {fail(w,409,"Já existe uma instalação em andamento ou na fila");return}
        }
        for i := range s.db.Deployments {
            j:=&s.db.Deployments[i]
            if j.DeviceID==in.ID && j.Manual && !terminalDeployment(j.Status) {
                j.Status="cancelled";j.Detail="Substituído pela escolha do coletor"
            }
        }
        job:=Deployment{ID:uid(),PackageID:pkg.ID,Tag:pkg.Tag,DeviceID:d.ID,DeviceName:d.Name,Status:"waiting",Detail:"Escolhido pelo coletor",Created:time.Now().Format(time.RFC3339),Manual:true}
        s.db.Deployments=append(s.db.Deployments,job)
        if err:=s.save();err!=nil {s.db.Deployments=old;fail(w,500,err.Error());return}
        reply(w,200,job)
    case "/api/admin/apk/release":
        if r.Method!="POST"{fail(w,405,"metodo");return}
        var in struct {PackageID string `json:"packageId"`; All bool `json:"all"`; IDs []string `json:"ids"`; Hidden bool `json:"hidden"`}
        if !readJSON(w,r,&in){return}
        s.Lock();defer s.Unlock()
        if _,ok:=s.findPackageLocked(in.PackageID);!ok{fail(w,404,"APK não encontrado");return}
        ids:=[]string{}
        if !in.Hidden && !in.All{
            for _, id:=range in.IDs {if _,ok:=s.devices[id];!ok || !validDeviceID(id){fail(w,400,"Coletor inválido");return};if !contains(ids,id){ids=append(ids,id)}}
            if len(ids)==0{fail(w,400,"Selecione os coletores");return}
        }
        if s.db.APKReleases==nil{s.db.APKReleases=map[string]APKReleasePolicy{}}
        previous,existed:=s.db.APKReleases[in.PackageID]
        old:=append([]Deployment(nil),s.db.Deployments...)
        if in.Hidden{delete(s.db.APKReleases,in.PackageID)}else{s.db.APKReleases[in.PackageID]=APKReleasePolicy{All:in.All,IDs:ids}}
        for i:=range s.db.Deployments{
            j:=&s.db.Deployments[i]
            if j.PackageID==in.PackageID && j.Manual && !terminalDeployment(j.Status) && j.Status!="installing" && !s.releaseAllowsLocked(j.PackageID,j.DeviceID){
                j.Status="cancelled";j.Detail="Liberação retirada pelo administrador"
            }
        }
        if err:=s.save();err!=nil {
            if existed{s.db.APKReleases[in.PackageID]=previous}else{delete(s.db.APKReleases,in.PackageID)}
            s.db.Deployments=old;fail(w,500,err.Error());return
        }
        reply(w,200,map[string]bool{"ok":true})
    case "/api/admin/apk/history/clear":
        if r.Method!="POST"{fail(w,405,"metodo");return}
        var in struct{ID string `json:"id"`}
        if !readJSON(w,r,&in){return}
        s.Lock();defer s.Unlock()
        old:=s.db.Deployments
        kept:=make([]Deployment,0,len(old))
        removed:=0
        for _,j:=range old{
            if terminalDeployment(j.Status)&&(in.ID==""||in.ID==j.ID){removed++;continue}
            kept=append(kept,j)
        }
        s.db.Deployments=kept
        if err:=s.save();err!=nil{s.db.Deployments=old;fail(w,500,err.Error());return}
        reply(w,200,map[string]int{"removed":removed})
    case "/api/admin/apk/delete":
        if r.Method!="POST"{fail(w,405,"metodo");return}
        var in struct{ID string `json:"id"`}
        if !readJSON(w,r,&in){return}
        s.Lock();defer s.Unlock()
        p,ok:=s.findPackageLocked(in.ID)
        if !ok || len(p.ID)!=64 || !isHex(p.ID){fail(w,404,"APK não encontrado");return}
        for _,j:=range s.db.Deployments{if j.PackageID==p.ID&&!terminalDeployment(j.Status){fail(w,409,"Há instalações pendentes; cancele ou aguarde antes de excluir");return}}
        // Move aside first; restore it if the database write fails.
        original:=s.apkPath(p.ID);trash:=original+".delete-"+uid();moved:=false
        if err:=os.Rename(original,trash);err==nil{moved=true}else if !os.IsNotExist(err){fail(w,409,"Arquivo ocupado ou sem permissão; tente novamente");return}
        old:=s.db.Packages;kept:=make([]APKPackage,0,len(old))
        for _,x:=range old{if x.ID!=p.ID{kept=append(kept,x)}}
        policy,existed:=s.db.APKReleases[p.ID]
        s.db.Packages=kept;delete(s.db.APKReleases,p.ID)
        if err:=s.save();err!=nil{
            s.db.Packages=old;if existed{s.db.APKReleases[p.ID]=policy};if moved{_ = os.Rename(trash,original)}
            fail(w,500,err.Error());return
        }
        warning:="";if moved{if err:=os.Remove(trash);err!=nil{warning="APK removido do catálogo; arquivo temporário precisa ser limpo no disco"}}
        reply(w,200,map[string]interface{}{"ok":true,"warning":warning})
    default:fail(w,404,"rota inválida")
    }
}
