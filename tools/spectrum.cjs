// SPDX-License-Identifier: AGPL-3.0-or-later
// Original Band artwork. The editor is a build-time dependency only, see docs/watchface.md.
const {createCanvas, Path2D} = require('@napi-rs/canvas')
const {resolve,join} = require('node:path')
const fs = require('node:fs')
const assert = require('node:assert/strict')
const HW = require(resolve(process.argv[2], 'editor/core.js'))
const dir = process.argv[3]
const WIDTH = 194, HEIGHT = 368
const digitPaths = [
  'M38 0C62 0 75 15 75 39V55C75 79 62 94 38 94S1 79 1 55V39C1 15 14 0 38 0Z M38 19C28 19 24 26 24 39V55C24 68 28 75 38 75S52 68 52 55V39C52 26 48 19 38 19Z',
  'M8 24L35 2H55V73H72V92H10V73H32V29L19 40Z',
  'M2 31C2 11 17 0 38 0C60 0 73 11 73 29C73 42 65 50 53 59L34 73H74V92H3V75C4 68 11 62 22 53L39 40C46 35 50 32 50 27C50 22 46 18 38 18C30 18 25 22 24 31Z',
  'M3 27C5 10 19 0 39 0C59 0 72 10 72 25C72 36 66 42 57 45C69 47 75 54 75 66C75 83 61 94 38 94C15 94 2 83 1 65H23C24 72 29 76 38 76C46 76 52 72 52 65C52 57 46 54 37 54H26V37H37C46 37 50 33 50 27C50 21 45 18 38 18C31 18 26 21 25 27Z',
  'M0 55L36 2H65V54H76V72H65V92H43V72H0Z M22 54H43V23Z',
  'M8 2H70V21H26L25 36C29 33 36 31 43 31C63 31 75 43 75 62C75 82 60 94 38 94C17 94 3 84 1 66H23C25 72 30 76 38 76C46 76 52 71 52 62S46 48 38 48C31 48 27 51 24 55H4Z',
  'M72 25H50C48 20 45 18 39 18C28 18 23 26 23 41C28 36 34 33 44 33C62 33 75 44 75 62C75 81 60 94 39 94C13 94 1 76 1 48C1 17 15 0 39 0C59 0 70 9 72 25Z M38 50C29 50 24 55 24 63S30 76 38 76C47 76 52 71 52 63S47 50 38 50Z',
  'M2 2H74V20L40 92H14L50 22H2Z',
  'M38 0C59 0 72 10 72 25C72 34 67 41 58 45C70 49 75 56 75 67C75 84 60 94 38 94S1 84 1 67C1 56 6 49 18 45C9 41 4 34 4 25C4 10 17 0 38 0Z M38 17C31 17 26 21 26 27S31 37 38 37S50 33 50 27S45 17 38 17Z M38 54C29 54 24 58 24 65S29 77 38 77S52 72 52 65S47 54 38 54Z',
  'M4 69H26C28 74 31 76 37 76C48 76 53 68 53 53C48 58 42 61 32 61C14 61 1 50 1 32C1 13 16 0 37 0C63 0 75 18 75 46C75 77 61 94 37 94C17 94 6 85 4 69Z M38 44C47 44 52 39 52 31S46 18 38 18C29 18 24 23 24 31S29 44 38 44Z'
]

function paint(w,h,scale,fn) {
  const canvas=createCanvas(Math.round(w*scale),Math.round(h*scale))
  const ctx=canvas.getContext('2d')
  ctx.scale(canvas.width/w,canvas.height/h)
  fn(ctx)
  return canvas
}
function image(canvas,format=HW.ARGB8888){
  const w=canvas.width,h=canvas.height
  return HW.fromRGBA(format,w,h,canvas.getContext('2d').getImageData(0,0,w,h).data,false)
}
function box(g,x,y,w,h,r,color){
  g.beginPath();g.roundRect(x,y,w,h,r);g.fillStyle=color;g.fill()
}
function gradient(g,a,b){
  const color=g.createLinearGradient(0,0,0,94)
  color.addColorStop(0,a);color.addColorStop(1,b)
  return color
}
function digit(g,n,kind) {
  g.fillStyle=kind===0?'#f5f8ff':kind===1?gradient(g,'#4ef6d1','#139afc'):gradient(g,'#51baff','#7955ff')
  g.fill(new Path2D(digitPaths[n]),'evenodd')
}
const white=[246,249,255,255], silver=[200,213,235,255]
const metrics=[
  // value type, x, y, width, font, colour, preview text
  [51,15,12,30,134,silver,'12'], [17,49,12,29,134,silver,'27'], [231,78,12,57,127,white,'周日'],
  [2,33,250,55,149,white,'72'], [4,125,250,56,149,white,'24°'],
  [0,32,300,66,134,white,'7826'], [142,122,300,67,134,white,'7h32']
]
const slots=[[59,17,45,0,3],[60,101,45,0,10],[61,17,146,1,6],[62,101,146,2,10]]
function background(g) {
  box(g,0,0,194,368,0,'black')
  const path=(d,color,w=0)=>{
    const shape=new Path2D(d)
    if(w){g.strokeStyle=color;g.lineWidth=w;g.lineCap='round';g.lineJoin='round';g.stroke(shape)}
    else {g.fillStyle=color;g.fill(shape)}
  }
  path('M49 19L44 32','#687994',1.7)
  box(g,141,19,32,14,4,'#424d61')
  box(g,175,23,2.5,6,1.2,'#8290a6')
  box(g,144,22,26,8,1,'#141a23')
  // Pulse, outside temperature, footprints and sleep.
  path('M24 274C21 271 13 266 13 260C13 254 20 251 24 257C28 251 35 254 35 260C35 266 27 271 24 274Z','#ff5a77')
  path('M111 265V255A3.5 3.5 0 0 1 118 255V265A6.5 6.5 0 1 1 111 265Z','#ffbc4f',2.4)
  path('M114.5 260V270M122 255H125M122 259H124','#ffbc4f',2.2)
  box(g,111.1,266.6,6.8,6.8,3.4,'#ffbc4f')
  path('M20 315C16 315 13 309 15 304C17 298 22 301 22 305L23 312Q23 315 20 315ZM18 317L23 316C27 323 19 325 18 317ZM29 318C25 318 25 316 25 312L26 306C28 301 34 305 33 311Q33 316 29 318ZM25 320L30 321C29 329 22 326 25 320Z','#38e4bb')
  path('M116 302C107 302 102 314 109 320C116 327 127 320 126 313C118 317 111 309 116 302Z','#ad91ff')
  path('M123 301Q123 305 127 306Q123 307 123 311Q122 307 118 306Q122 305 123 301Z','#d7c9ff')
  box(g,16,289,162,1,0,'#1d222e')
  for(let i=0;i<4;i++){
    g.save();g.translate(87+i*7,346);g.rotate(.235)
    const h=[7,13,18,10][i]
    box(g,-2.7,-h/2,5.4,h,2.7,['#28edc2','#12cded','#3484ff','#9262ff'][i]);g.restore()
  }
}
function preview(scale,sample=[0,9,4,1]){
  return paint(WIDTH,HEIGHT,scale,g=>{
    background(g)
    slots.forEach(([,x,y,k],i)=>{g.save();g.translate(x,y);digit(g,sample[i],k);g.restore()})
    g.textAlign='center';g.textBaseline='middle'
    for(const [source,x,y,w,font,col,label] of metrics){
      const size=font===149?24:font===127?17:19
      g.font='bold '+size+'px "Microsoft YaHei","Arial",sans-serif'
      g.fillStyle='rgb('+col.slice(0,3).join(',')+')'
      g.fillText(label,x+w/2,y+14,w-1)
    }
    box(g,144,22,20,8,1,'#4ee8bf')
  })
}

async function main(){
  fs.mkdirSync(dir,{recursive:true})
  const face=await HW.newFace('Spectrum','HWHD07')
  const {images}=face
  const frame=preview(506/WIDTH)
  const shrink=(w,h)=>paint(w,h,1,g=>g.drawImage(frame,0,0,w,h))
  images[0]=image(shrink(126,238),HW.RGB565)
  images[1]=image(paint(WIDTH,HEIGHT,1,background),HW.RGB565)
  const ids=new Map()
  for(const [source,x,y,style,count] of slots) {
    const digits=Array.from({length:count},(_,n)=>{
      const key=style*10+n
      if(!ids.has(key))ids.set(key,images.push(image(paint(76,94,1,g=>digit(g,n,style))))-1)
      return ids.get(key)
    })
    face.layout=HW.addLayer(face.layout,1,{kind:'digit',source,x,y,digits}).layout
  }
  for(const [source,x,y,w,font,color] of metrics){
    const rect={x,y,w,h:28}
    face.layout=HW.addWidget(face.layout,{rect,layers:[{...rect,kind:'text',source,color,font,align:1}]}).layout
  }
  const rect={x:144,y:22,w:26,h:8}
  const battery=images.push(image(paint(26,8,1,g=>box(g,0,0,26,8,1,'#4ee8bf'))))-1
  face.layout=HW.addWidget(face.layout,{rect,layers:[{...rect,kind:'bar',source:163,image:battery}]}).layout
  const bin=HW.buildBin(face)
  const xml=Buffer.from(new TextDecoder().decode(face.entries.find(e=>e.name==='description.xml').data)
    .replace('<title-cn>Spectrum','<title-cn>光谱').replaceAll('>me<','>Band<'))
  const files=[
    {name:'description.xml',data:xml},{name:'com.huawei.watchface',data:bin},
    {name:'preview/cover.jpg',data:shrink(506,960).toBuffer('image/jpeg',96)},
    {name:'preview/icon_small.jpg',data:shrink(206,390).toBuffer('image/jpeg',96)}
  ]
  const hashes=await Promise.all(files.map(f=>HW.sha256(f.data)))
  const hwt=await HW.writeZip([...files,{name:'hashCode',data:Buffer.from(hashes.join(','))}])
  const saved=await HW.openHwt(hwt)
  assert.deepEqual(HW.buildBin(saved),bin)
  const layers=HW.readElements(saved.layout,saved.images,saved.screen).filter(l=>l.kind!=='widget')
  assert.deepEqual(layers.slice(1).map(l=>l.source),[59,60,61,62,51,17,231,2,4,0,142,163])
  assert(bin.length<800000 && hwt.length<1300000 && face.layout.length<19000)
  fs.writeFileSync(join(dir,'Band-Spectrum.hwt'),hwt)
  fs.writeFileSync(join(dir,'Band-Spectrum.png'),preview(2).toBuffer('image/png'))
  console.log('HWHD07:',hwt.length,'bytes,',bin.length,'on device,',images.length,'pictures,',layers.length,'layers')
}
main().catch(e=>{console.error(e);process.exitCode=1})
