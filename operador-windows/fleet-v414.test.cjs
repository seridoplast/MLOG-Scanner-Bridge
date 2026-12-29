const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const html=fs.readFileSync(__dirname+'/web/index.html','utf8');
function cut(name,next){const a=html.indexOf('function '+name+'('),b=html.indexOf(next,a);assert(a>=0&&b>a);return html.slice(a,b)}
const functions=[
 cut('ver','function eligibility('),
 cut('terminalJob','function policyAllows('),
 cut('policyAllows','let releaseKey='),
 cut('fleetVersion','function renderFleet(')
].join('\n');
const settings={packages:[{id:'a',tag:'v4.2.4'},{id:'b',tag:'v4.2.5'}],apkReleases:{a:{ids:['x']},b:{all:false,ids:['y']}},deployments:[]};
const context=vm.createContext({state:settings});
vm.runInContext(functions,context);
const f=(id,version)=>context.fleetVersion({id,bridgeVersion:version});
assert.equal(f('x','4.2.3').kind,'pending');
assert.equal(f('x','4.2.4').kind,'current');
assert.equal(f('x','4.2.4').target,'v4.2.4');
assert.equal(f('z','4.2.3').kind,'none');
assert.equal(f('y','4.2.4').target,'v4.2.5');
settings.deployments.push({deviceId:'x',tag:'v4.2.5',status:'downloading'});
assert.equal(f('x','4.2.4').label,'Baixando');
settings.deployments[0].status='cancelled';
assert.equal(f('x','4.2.4').kind,'current');
console.log('fleet-v414 OK');
