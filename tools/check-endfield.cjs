// SPDX-License-Identifier: AGPL-3.0-or-later
// Run on the files that actually ship. The test does not read the source paintings.
const fs=require('node:fs')
const {resolve,join}=require('node:path')
const assert=require('node:assert/strict')
const {createCanvas,loadImage}=require('@napi-rs/canvas')
const HW=require(resolve(process.argv[2],'editor/core.js'))
const {decode,budget}=require('./endfield.cjs')
const root=resolve(process.argv[3]||'app/src/main/assets')

function region(c,x,y,w,h){return c.getContext('2d').getImageData(x,y,w,h).data}
function mean(c,ch,...rect){
  const d=region(c,...rect)
  let sum=0
  for(let n=ch;n<d.length;n+=4)sum+=d[n]
  return sum*4/d.length
}
const content=(c,r)=>Buffer.from(region(c,...r))
/** Data numbers, their limits and the temperature glyph are checked separately from scenes. */
function fields(render,layers,a){
  const find=s=>layers.find(e=>e.source===s)
  for(const [value,kind] of [[1,'number'],[2,'number'],[4,'text'],[9,'number'],[54,'digit'],[163,'bar']]){
    assert.equal(find(value)?.kind,kind,'missing value source '+value)
  }
  for(const [s,n] of [[59,3],[60,10],[61,6],[62,10]])assert.equal(find(s).digits.length,n)
  const badge=find(54).digits
  assert.equal(badge.length,11)
  for(let i=0;i<=10;i++)assert.equal(badge[i]===badge[0],i<=2)
  // Whether 21% selects slot 3 is a firmware detail. Our proof models upper-bound buckets.
  for(const power of [0,1,10,19,20,21,30,82,100]){
    const c=render({power,hour:21})
    const p=a?[17,84,5,12]:[17,280,5,12]
    assert.equal(mean(c,0,...p)-mean(c,1,...p)>85,power<=20)
    if(power>=20){
      const bar=a?[71,87,3,10]:[70,282,3,10]
      assert.equal(mean(c,0,...bar)-mean(c,1,...bar)>80,power===20)
    }
  }
  for(const [source,key,v] of [[1,'kcal',1456],[2,'pulse',135],[4,'temp',-12],[9,'power',100]]){
    const {x,y,w,h}=find(source)
    assert.notDeepEqual(content(render(),[x,y,w,h]),content(render({[key]:v}),[x,y,w,h]))
  }
  assert(find(4).x+find(4).w<=(a?154:160),'temperature touches unit')
}

function plant(render,layers){
  const bridge=[13,265,64,30],door=[97,221,27,20],tower=[147,128,11,63],tip=[148,78,3,7]
  const meters=layers.filter(e=>e.source===158)
  assert(meters.every(e=>e.kind==='bar') && meters.some(e=>e.y===301))
  const [idle,walk,gate,almost,full]=[0,200,300,499,500].map(kcal=>render({kcal}))
  assert(mean(walk,0,...bridge)>mean(idle,0,...bridge)+25)
  assert.deepEqual(content(idle,door),content(walk,door))
  assert(mean(gate,0,...door)>mean(walk,0,...door)+75)
  assert.deepEqual(content(gate,tower),content(idle,tower))
  assert(mean(almost,0,...tower)>mean(gate,0,...tower)+55)
  assert(mean(almost,2,...tip)-mean(full,2,...tip)>90)
  const scene=[0,110,194,195]
  assert.deepEqual(content(full,scene),content(render({kcal:650}),scene))
  assert.deepEqual(content(walk,scene),content(render({kcal:100,goal:250,hour:22}),scene))
  const counts=[...Array(101).keys()].map(i=>{
    const v=render({kcal:5*i})
    return mean(v,0,13,301,168,4)
  })
  for(let i=1;i<counts.length;i++)assert(counts[i]>=counts[i-1]-.1)
}

function pool(render,layers){
  const periods=layers.find(e=>e.source===99)
  assert.equal(periods.kind,'digit')
  assert.equal(periods.digits.length,12)
  assert.equal(new Set(periods.digits).size,4)
  const pictures=[7,17,19,21].map(hour=>content(render({hour}),[0,51,194,219]))
  assert.equal(new Set(pictures.map(p=>p.toString('base64'))).size,4)
  for(let hour=0;hour<24;hour++)for(const minute of [0,59]){
    const expected=hour<7||hour>=21?3:hour<17?0:hour<19?1:2
    const c=render({hour,minute,power:minute?20:21,kcal:minute?1234:0})
    assert.deepEqual(content(c,[0,51,194,219]),pictures[expected])
  }
  const blue=render({hour:7}),red=render({hour:21})
  assert(mean(blue,2,83,151,25,20)>mean(blue,0,83,151,25,20))
  assert(mean(red,0,83,151,25,20)>mean(red,2,83,151,25,20))
  assert(mean(blue,2,107,305,72,45)>mean(blue,0,107,305,72,45))
  assert(mean(red,0,107,305,72,45)>mean(red,2,107,305,72,45))
}

async function verify(name){
  const path=join(root,'Band-'+name)
  const file=fs.readFileSync(path+'.hwt'),face=await HW.openHwt(file)
  assert.equal(face.title,name)
  const hashes=Buffer.from(face.entries.find(e=>e.name==='hashCode').data).toString()
  const entries=face.entries.filter(e=>e.name!=='hashCode')
  assert.equal((await Promise.all(entries.map(e=>HW.sha256(e.data)))).join(','),hashes)
  assert.deepEqual(HW.buildBin(face),face.originalBin)
  const {render,layers}=decode(face),a=name==='Frostworks'
  assert.deepEqual([face.screen.w,face.screen.h],[194,368])
  assert.deepEqual([face.images[0].w,face.images[0].h],[126,238])
  assert(!HW.references(face.layout).has(0),'thumbnail is not a live layer')
  const {structure,cache}=budget(face)
  assert(structure<=19*1024 && cache<=790*1024 && layers.length<=25)
  assert(face.originalBin.length<=800*1024 && file.length<=1300000)
  assert(layers.every(e=>e.x>=0 && e.y>=0 && e.x+e.w<=194 && e.y+e.h<=368))
  fields(render,layers,a)
  if(a)plant(render,layers)
  else pool(render,layers)
  for(let i=0;i<4;i++){
    const example=a?{kcal:[0,200,300,500][i]}:{hour:[7,17,19,21][i],minute:0}
    const art=await loadImage(path+'-'+i+'.webp')
    const c=createCanvas(194,368)
    c.getContext('2d').drawImage(art,0,0)
    assert.deepEqual(c.data(),render(example).data(),'packaged phone preview disagrees with HWT')
  }
  console.log(name+' OK, '+layers.length+' layers, '+structure+' layout bytes, '+cache+' cached picture bytes')
}
;(async()=>{await verify('Frostworks');await verify('GlowPool')})().catch(e=>{console.error(e);process.exitCode=1})
