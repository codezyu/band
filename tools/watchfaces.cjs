// SPDX-License-Identifier: AGPL-3.0-or-later
// Build HWHD07 assets and the independent photo and sample overlays used in the Android editor.
const {createCanvas,loadImage,Path2D}=require('@napi-rs/canvas')
const {resolve,join}=require('node:path')
const fs=require('node:fs')
const assert=require('node:assert/strict')
const HW=require(resolve(process.argv[2],'editor/core.js'))
const out=process.argv[3]
const W=194,H=368,light='#fffefa',dark='#111417',gold='#ffcf22',acid='#ffe800'
const sample={1:'438',2:'76',9:'82',4:'24°'}
const faces=[
  {id:'Frontier',name:'终末地',time:[17,44,36,50,dark],temp:[113,10,62,28,134,dark]},
  {id:'SnowLeopard',name:'雪豹',time:[19,39,35,45,light],temp:[125,10,55,26,134,light]},
  {id:'Summit',name:'日照金山',time:[25,37,32,43,light],temp:[43,90,54,26,134,light]}
]
function paint(w,h,fn,width=w,height=h){
  const c=createCanvas(width,height),g=c.getContext('2d')
  g.scale(width/w,height/h);g.imageSmoothingEnabled=true;g.imageSmoothingQuality='high'
  fn(g)
  return c
}
const frame=fn=>paint(W,H,fn,506,960)
const scale=(c,w,h)=>paint(w,h,g=>g.drawImage(c,0,0,w,h))
function image(c,fmt=HW.ARGB8888){
  return HW.fromRGBA(fmt,c.width,c.height,c.getContext('2d').getImageData(0,0,c.width,c.height).data,false)
}
function label(g,text,x,y,size,color,width,font='Arial'){
  g.save()
  g.font='bold '+size+'px "'+font+'"'
  g.textAlign='center';g.textBaseline='middle';g.fillStyle=color
  g.fillText(text,x,y,width)
  g.restore()
}
function icon(g,i,x,y,size,color) {
  g.save();g.translate(x,y);g.scale(size/24,size/24);g.translate(-12,-12);g.fillStyle=color
  const paths=[
    'M12 0C14 6 4 8 6 15C4 14 3 12 3 10C-2 23 14 28 20 19C23 15 22 9 18 5Q19 10 16 11Q17 4 12 0Z M13 12C13 15 9 16 9 19A3.3 3.3 0 1 0 15.5 19Q15 15 13 12Z',
    'M12 22L3 13C-3 7.5 4-2.8 12 5.2C19.7-2.8 27 7.5 21 13Z',
    'M2 5H19Q21 5 21 7V17Q21 19 19 19H2Q0 19 0 17V7Q0 5 2 5Z M22 9H24V15H22Z M12 6L6 13H10L9 18L15 11H11Z',
    'M7 12V4A3.5 3.5 0 0 1 14 4V12A6 6 0 1 1 7 12Z M9.5 5h2v10h-2z M16 4H21V6H16Z M16 8H19V10H16Z'
  ]
  g.fill(new Path2D(paths[i]),'evenodd');g.restore()
}
function clockGlyph(g,digit,x,y,w,h,color) {
  g.save()
  g.font='bold 100px "Arial"'
  const m=g.measureText(digit)
  const sx=(w-4)/(g.measureText('0').actualBoundingBoxRight+g.measureText('0').actualBoundingBoxLeft)
  const sy=h/(m.actualBoundingBoxAscent+m.actualBoundingBoxDescent)
  g.translate(x+w/2-(m.actualBoundingBoxRight-m.actualBoundingBoxLeft)*sx/2,y+m.actualBoundingBoxAscent*sy)
  g.scale(sx,sy);g.fillStyle=color;g.fillText(digit,0,0);g.restore()
}
function furniture(g,f){
  const [,y,,h,fg]=f.time
  if(f.id==='Frontier'){
    g.fillStyle=dark
    g.fill(new Path2D('M14 34L26 13L34 27H29L26 22L19 34ZM23 34L26 28L30 34ZM32 29H37L40 34H35Z'))
    label(g,'ENDFIELD',76,24,12,dark,62)
    g.fillStyle=acid;g.fillRect(114,11,60,26)
    for(let i=0;i<5;i++){
      g.fillStyle=i<3?dark:acid
      g.fill(new Path2D('M'+(18+5.5*i)+' 105h3l-3 8h-3Z'))
    }
    g.fillStyle='#56595e';g.fillRect(51,109,62,1);g.fillRect(117,109,7,1);g.fillRect(120,106,1,7)
  }else{
    // Always retain contrast if a bright user photo fills the display.
    const shade=g.createLinearGradient(0,0,0,H)
    for(const [stop,a] of [[0,.79],[.2,.56],[.39,0],[.6,0],[.8,.66],[1,.89]])
      shade.addColorStop(stop,'rgba(1,4,9,'+a+')')
    g.fillStyle=shade;g.fillRect(0,0,W,H)
    g.strokeStyle=gold;g.lineWidth=2.5
    if(f.id==='SnowLeopard'){
      g.strokeRect(19,14,13,19)
      label(g,'W I L D',64,24,13,light,50)
      icon(g,3,119,23,18,light)
      g.fillStyle=gold;g.fillRect(74,350,46,2)
    }else{
      g.strokeRect(13,17,168,333)
      icon(g,3,36,103,17,light)
      icon(g,2,108,103,18,gold)
      label(g,'%',164,103,12,light,14)
      g.fillStyle='#73797e';g.fillRect(97,279,1,53)
    }
  }
  for(const dy of [.32,.71]){
    g.beginPath();g.roundRect(94,y+h*dy-3,6,6,f.id==='Frontier'?1:3)
    g.fillStyle=fg;g.fill()
  }
  const wide=f.id==='Summit',baseline=wide?278:f.id==='Frontier'?300:292
  const columns=wide?[57,137]:[39,97,155]
  columns.forEach((x,i)=>{
    icon(g,i,x,baseline,wide?22:18,f.id==='Frontier'?acid:gold)
    label(g,['KCAL','BPM','%'][i],x,baseline+(wide?53:45),i===2?13:11,light,45)
    if(!wide && i<2){g.fillStyle='#42464c';g.fillRect(x+29,baseline+3,1,42)}
  })
}
function geometry(f){
  const [x,y,w,h,color]=f.time
  const clock=[x,x+w,194-x-2*w,194-x-w].map((pos,i)=>({x:pos,y,w,h,color,source:59+i}))
  const rows=f.id==='Summit'?
    [[1,20,289,74,36,169,light],[2,101,289,72,36,169,light],[9,115,90,44,26,134,light]]:
    [1,2,9].map((s,i)=>[s,11+58*i,f.id==='Frontier'?308:300,56,31,i===0?135:149,light])
  rows.push([4,...f.temp])
  return {clock,widgets:rows.map(([source,x,y,w,h,font,color])=>({source,x,y,w,h,font,color}))}
}
function values(g,f,time='1008',samples=sample){
  const {clock,widgets}=geometry(f)
  clock.forEach(({x,y,w,h,color},i)=>clockGlyph(g,time[i],x,y,w,h,color))
  for(const {source,x,y,w,h,font,color} of widgets)
    label(g,samples[source],x+w/2,y+h/2,HW.FONTS[font][0],color,w-2,HW.FONTS[font][1])
}
async function build(f){
  const art=await loadImage(join(__dirname,'watchface-art',f.id+'.png'))
  const factor=Math.max(W/art.width,H/art.height)
  const background=g=>{
    const w=art.width*factor,h=art.height*factor
    g.drawImage(art,(W-w)/2,(H-h)/2,w,h)
    furniture(g,f)
  }
  const preview=frame(g=>{background(g);values(g,f)})
  const prefix=join(out,'Band-'+f.id)
  fs.writeFileSync(prefix+'-Preview.png',preview.toBuffer('image/png'))
  if(f.id!=='Frontier'){
    fs.writeFileSync(prefix+'-overlay.png',frame(g=>furniture(g,f)).toBuffer('image/png'))
    fs.writeFileSync(prefix+'-sample.png',frame(g=>values(g,f)).toBuffer('image/png'))
  }
  const face=await HW.newFace(f.id,'HWHD07')
  const {images}=face
  images[0]=image(scale(preview,126,238),HW.RGB565)
  images[1]=image(paint(W,H,background),HW.RGB565)
  const {clock,widgets}=geometry(f)
  const {w,h,color}=clock[0]
  const ids=Array.from({length:10},(_,n)=>images.push(image(paint(w,h,g=>clockGlyph(g,String(n),0,0,w,h,color))))-1)
  for(const {source,x,y} of clock){
    const count=source===59?3:source===61?6:10
    face.layout=HW.addLayer(face.layout,1,{kind:'digit',source,x,y,digits:ids.slice(0,count)}).layout
  }
  for(const {source,x,y,w,h,font,color} of widgets){
    const rect={x,y,w,h}
    assert(HW.FONT_SETS.band.includes(font))
    const rgba=color.slice(1).match(/../g).map(v=>parseInt(v,16)).concat(255)
    face.layout=HW.addWidget(face.layout,{rect,layers:[{...rect,kind:'text',source,color:rgba,font,align:1}]}).layout
  }
  const bin=HW.buildBin(face)
  const xml=Buffer.from(new TextDecoder().decode(face.entries.find(e=>e.name==='description.xml').data)
    .replace('<title-cn>'+f.id,'<title-cn>'+f.name).replaceAll('>me<','>Band<'))
  const files=[{name:'description.xml',data:xml},{name:'com.huawei.watchface',data:bin},
    {name:'preview/cover.jpg',data:preview.toBuffer('image/jpeg',96)},
    {name:'preview/icon_small.jpg',data:scale(preview,206,390).toBuffer('image/jpeg',96)}]
  const hashes=await Promise.all(files.map(f=>HW.sha256(f.data)))
  const hwt=await HW.writeZip([...files,{name:'hashCode',data:Buffer.from(hashes.join(','))}])
  const saved=await HW.openHwt(hwt)
  assert.deepEqual(HW.buildBin(saved),bin)
  const layers=HW.readElements(saved.layout,saved.images,saved.screen).filter(l=>l.kind!=='widget')
  assert.deepEqual(layers.slice(1).map(l=>l.source),[59,60,61,62,1,2,9,4])
  assert(layers.every(l=>l.x>=0 && l.y>=0 && l.x+l.w<=W && l.y+l.h<=H))
  assert(bin.length<800000 && hwt.length<1300000 && face.layout.length<19000)
  fs.writeFileSync(prefix+'.hwt',hwt)
  console.log(f.id,hwt.length,'bytes,',bin.length,'on device,',layers.length,'layers')
}
fs.mkdirSync(out,{recursive:true})
;(async()=>{for(const face of faces)await build(face)})().catch(e=>{console.error(e);process.exitCode=1})
