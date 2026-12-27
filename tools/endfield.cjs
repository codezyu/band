// SPDX-License-Identifier: AGPL-3.0-or-later
// Compile the approved Endfield artwork for the 194 × 368 HWHD07 display.
// node tools/endfield.cjs ../huawei-watchface-editor <output-directory>
const fs=require('node:fs')
const {resolve,join}=require('node:path')
const assert=require('node:assert/strict')
const {createCanvas,loadImage,Path2D,ImageData}=require('@napi-rs/canvas')
const HW=require(resolve(process.argv[2],'editor/core.js'))
const layout=require('./watchface-art/endfield/layout.json')
const out=process.argv[3] && resolve(process.argv[3])
const [W,H]=layout.canvas
const ink='#0d1317',gold='#ffdb19',white='#fbfcff',deep='#09121a'
const screen={x:0,y:0,w:W,h:H}
const sources={calories:1,pulse:2,temp:4,battery:9,batteryStep:54,hourTens:59,
  hour:60,minuteTens:61,minute:62,period:99,calorieRatio:158,batteryRatio:163}

function paint(w,h,draw,scale=1){
  const c=createCanvas(w*scale,h*scale),g=c.getContext('2d')
  g.imageSmoothingEnabled=true
  g.imageSmoothingQuality='high'
  g.scale(scale,scale)
  draw(g)
  return scale===1?c:resize(c,w,h)
}
const resize=(c,w,h)=>paint(w,h,g=>g.drawImage(c,0,0,w,h))
const read=c=>c.getContext('2d').getImageData(0,0,c.width,c.height).data
const pixels=(c,format=HW.ARGB8888)=>HW.fromRGBA(format,c.width,c.height,read(c),false)
function fill(g,x,y,w,h,color){g.fillStyle=color;g.fillRect(x,y,w,h)}
function path(g,d,color){g.fillStyle=color;g.fill(new Path2D(d),'evenodd')}
function label(g,text,x,y,size,width,color,spacing=0){
  g.save()
  g.font='bold '+size+'px Arial, sans-serif'
  g.fillStyle=color
  g.textBaseline='alphabetic'
  g.textAlign='center'
  g.translate(x,y)
  const letters=Array.from(text),sizes=letters.map(t=>g.measureText(t).width)
  const natural=sizes.reduce((a,b)=>a+b,0)+spacing*(letters.length-1)
  g.scale(width/natural,1)
  let left=-natural/2
  letters.forEach((t,i)=>{g.fillText(t,left+sizes[i]/2,0);left+=sizes[i]+spacing})
  g.restore()
}
function shade(g,stops){
  const ramp=g.createLinearGradient(0,0,0,H)
  for(const [position,c] of stops)ramp.addColorStop(position,c)
  fill(g,0,0,W,H,ramp)
}
function colon(g,y,h,color){
  for(const p of [.274,.684])fill(g,93.6,y+h*p-3.25,6.8,6.5,color)
}
function stats(g,s,color){
  const [x,bottom]=s.kcalBaselineCenter,y=s.unitBaselineY
  label(g,'KCAL',x,y,11.6,37,color,1.35)
  label(g,'BPM',s.heartBaselineCenter[0],y,11.6,30,'#ff9385',1.42)
  path(g,'M99 '+(y-7)+'h1.25l-5.6 '+(bottom-y+7)+'h-1.25Z','#727881')
}
function segmented(g,x,y,w,h,skew,color){
  g.save();g.translate(x,y);g.transform(1,0,-Math.tan(skew*Math.PI/180),1,0,0)
  for(let n=0;n<10;n++)fill(g,n*w/10,0,w/10-(h>5?1.05:2.35),h,color)
  g.restore()
}
function furniture(g,f,phase=0){
  const a=f.factory,p=f.place
  if(a){
    shade(g,[[0,'#f8f7f7'],[.08,'#f8f7f7'],[.11,'#f8f7f7cc'],[.18,'#f8f7f700']])
    shade(g,[[.756,'#0b0e1300'],[.797,'#0b0e131f'],[.825,'#0b0e13d6'],[.849,'#0b0e13']])
    label(g,'ENDFIELD',60,22.6,13,83,ink,1.6)
    path(g,'M122 8H169L178 17V28H116Z',gold)
    colon(g,p.clockTop,p.clockHeight,ink)
    segmented(g,15,p.energyBarY,168,3.3,26,'#50565b')
  }else{
    const base=['#091924','#151718','#1c1019','#1c070b'][phase]
    shade(g,[[0,base+'f2'],[.079,base+'eb'],[.106,base+'cc'],[.143,base+'00'],
      [.715,base+'00'],[.766,base+'cc'],[.82,deep],[1,deep]])
    path(g,'M128 278h1.4l-4.5 17h-1.4Z','#8c8b8b')
    colon(g,p.clockTop,p.clockHeight,phase>1?'#ff5949':'#ffd349')
    // The minute punches are transparent. Their backlight is part of the selected scene.
    for(const x of [107,145])fill(g,x,p.clockTop,34,p.clockHeight,layout.pool[phase].minuteColor)
  }
  stats(g,p,a?gold:layout.pool[phase].minuteColor)
  const [x,y]=p.temperatureCenter
  label(g,'°C',x+14.5,y+4.8,14,16,a?ink:white,-.5)
  const [bx,by]=p.batteryTopLeft
  segmented(g,bx+55,by+2,51,14,16,a?'#9ca6ad':'#4d545c')
}

async function create(id,title,factory){
  const face=await HW.newFace(id,'HWHD07')
  const place=layout.placement[factory?'factory':'pool']
  function add(c,format){return face.images.push(pixels(c,format))-1}
  function layer(group,spec){face.layout=HW.addLayer(face.layout,group,spec).layout}
  function widget(rect,layers){face.layout=HW.addWidget(face.layout,{rect,layers}).layout}
  return {face,id,title,factory,place,add,layer,widget}
}
function clock(f){
  const {clockTop:y,clockHeight}=f.place,h=Math.round(clockHeight)
  const design=layout.numerals
  function glyphs(color,mask=false){
    return design.d.map(d=>f.add(paint(34,h,g=>{
      if(mask){
        fill(g,0,0,34,h,deep)
        g.globalCompositeOperation='destination-out'
      }
      g.scale(layout.placement.clock.digitScaleX,h/design.box[1])
      path(g,d,color)
    },4)))
  }
  const hours=glyphs(f.factory?ink:white)
  const minutes=f.factory?hours:glyphs(white,true)
  const layers=[sources.hourTens,sources.hour,sources.minuteTens,sources.minute].map((source,i)=>({
    kind:'digit',x:[15,53,107,145][i],y,source,
    digits:(i<2?hours:minutes).slice(0,[3,10,6,10][i])
  }))
  // Fara supports selected hour/minute pictures in a widget. Keep them above the date group.
  if(f.factory)for(const s of layers)f.layer(1,s)
  else f.widget({x:15,y,w:164,h},layers)
}

function numerals(f,w,h,color){
  return Array.from({length:10},(_,i)=>f.add(paint(w,h,g=>{
    g.font='bold 100px Arial, sans-serif'
    const m=g.measureText(String(i))
    const height=m.actualBoundingBoxAscent+m.actualBoundingBoxDescent
    g.translate(w/2,h*m.actualBoundingBoxAscent/height)
    g.scale((w-1)/g.measureText('0').width,h/height)
    g.fillStyle=color;g.textAlign='center'
    g.fillText(String(i),0,0)
  },4)))
}
function data(f){
  const a=f.factory,s=f.place
  const empty=f.face.images.push(HW.blankImage())-1
  function number(source,x,y,w,h,digits){
    return {kind:'number',x:Math.round(x-w/2),y,w,h,source,digits,defaults:[empty,empty],align:1}
  }
  const w=a?18:16,h=a?25:22,list=numerals(f,w,h,white)
  for(const [source,places,[x,y]] of [[sources.calories,4,s.kcalBaselineCenter],[sources.pulse,3,s.heartBaselineCenter]]){
    const spec=number(source,x,Math.round(y)-h,places*w,h,list)
    f.widget(spec,[spec])
  }
  const [cx,cy]=s.temperatureCenter
  const temp={kind:'text',x:cx-27,y:cy-11,w:32,h:22,source:sources.temp,font:134,align:1,
    color:a?[13,19,23,255]:[251,252,255,255]}
  f.widget(temp,[temp])
  const [x,y]=s.batteryTopLeft.map(Math.round)
  const normal=a?gold:white
  const barImage=f.add(paint(55,14,g=>{
    g.translate(4,0);g.transform(1,0,-Math.tan(16*Math.PI/180),1,0,0)
    for(let i=0;i<10;i++)fill(g,5.1*i,0,4.05,14,i<2?'#f03739':normal)
  },3))
  const flag=low=>f.add(paint(107,18,g=>{
    path(g,'M0 0H51L46 17H0Z',low?(a?'#d81c2b':'#ff6061'):(a?ink:'#eceff4'))
    label(g,'%',38,13,11,10,a?white:ink)
    // At normal power cover the warning portion of the live bar with the regular colour.
    if(!low){
      g.translate(55,2);g.transform(1,0,-Math.tan(16*Math.PI/180),1,0,0)
      for(let i=0;i<2;i++)fill(g,5.1*i,0,4.05,14,normal)
    }
  },3))
  const alert=flag(true),charged=flag(false)
  f.widget({x,y,w:107,h:18},[
    {kind:'bar',x:x+51,y:y+2,w:55,h:14,image:barImage,source:sources.batteryRatio},
    {kind:'digit',x,y,digits:Array.from({length:11},(_,n)=>10*n<=layout.sample.low?alert:charged),source:sources.batteryStep},
    number(sources.battery,x+19,y+2,27,12,numerals(f,9,12,a?white:ink))
  ])
}

// A native LineRes reveals the first floor(ratio * width) columns. Transparent
// margins let several bands on the same calorie ratio light up at different times.
// Map the two registered paintings into these disjoint light masks offline.
// Limit the vertical extent of each transparent image too. The watch caches
// its decoded pixels, including transparent margins, in 790 KiB of PSRAM.
const spans=[ // left, right (exclusive), top, bottom
  [12,194,263,300],[34,194,218,291],[57,194,169,283],[79,194,178,270],
  [0,194,126,248],[0,176,105,188],[0,158,74,145],
  [106,194,141,293],[0,94,145,268],[0,28,181,268],
  [0,149,75,88],[0,150,75,88],[0,151,75,88]
]
function light(g,x,y,r,opacity){
  const a=g.createRadialGradient(x,y,0,x,y,r)
  a.addColorStop(0,'rgba(255,255,223,.95)');a.addColorStop(.22,'rgba(255,238,122,.65)')
  a.addColorStop(.58,'rgba(255,191,18,.28)');a.addColorStop(1,'rgba(255,181,0,0)')
  g.save();g.globalAlpha=opacity;fill(g,x-r,y-r,r*2,r*2,a);g.restore()
}
function factory(f,images){
  const y0=layout.factory.artOffsetY
  const [idle,on]=layout.factory.heat.map((name,n)=>paint(W,H,g=>{
    fill(g,0,0,W,H,'#f8f7f7');g.drawImage(images[name],0,y0,W,H)
    if(n){
      g.save();g.translate(0,y0);g.scale(W/911,H/1727)
      light(g,542,931,144,.5);light(g,716,529,117,.4)
      light(g,60,711,43,.75);light(g,766,281,36,.76)
      light(g,699,179,58,.97)
      for(const [r,color] of [[12,'#ffb000'],[6,'#ffffd0']]){
        g.fillStyle=color;g.beginPath();g.arc(699,179,r,0,2*Math.PI);g.fill()
      }
      g.restore()
    }
    furniture(g,f)
  },3))
  f.face.images[1]=pixels(idle,HW.RGB565)
  const off=read(idle),lit=read(on)
  const plates=spans.map(([x,end,lo,hi])=>({x,w:end-x,lo,hi,top:H,bottom:0,points:[]}))
  const [,bridgeEnd,gateEnd,towerEnd]=layout.factory.chargeMilestones
  const rail=[ [70,1166],[132,1149],[180,1128],[231,1109],[289,1092],[347,1066],
    [399,1044],[449,1025],[495,1004],[543,985],[586,971] ]
  function assign(x,y){
    const u=(x+.5)*911/W,v=(y+.5-y0)*1727/H
    // Give the beacon its own last column on each of three progress images.
    // The distant light is only three physical pixels wide on the band.
    if(Math.abs(x-149)<=1 && Math.abs(y-81)<=3)return 10+x-148
    let target,min=bridgeEnd,max=1
    if(v>=944 && u>=58 && u<=592 && v>=1131-.32*u && v<1403-.68*u){
      let i=rail.findIndex(([end])=>end>=u)
      if(i<0)i=rail.length-1
      i=Math.max(1,i)
      const l=rail[i-1][0],r=rail[i][0]
      target=bridgeEnd/(rail.length-1)*(i-1+(u-l)/(r-l));min=0;max=bridgeEnd
    }else if(v>=795 || (u<385 && v>=626)){
      target=v<1037 && u>=391 && u<=695 ? .47 : .56
      max=gateEnd
    }else if(v>=330){
      target=gateEnd+(towerEnd-gateEnd)*(795-v)/465
      min=gateEnd;max=.98
    }else{
      if(v<225)return -1
      target=.976;min=.94;max=.9999
    }
    let best=-1,error=Infinity
    for(const [i,s] of plates.entries()){
      if(y<s.lo || y>s.hi)continue
      const at=(x+1-s.x)/s.w
      if(at<=min || at>max)continue
      if(Math.abs(at-target)<error){best=i;error=Math.abs(at-target)}
    }
    return best
  }
  for(let y=74;y<301;y++)for(let x=0;x<W;x++){
    const j=4*(W*y+x)
    // Ignore subpixel differences in the rock, pipes and snow between paintings.
    if(Math.abs(x-149)>1 || Math.abs(y-81)>3){
      if(lit[j]-off[j]<8 && lit[j+1]-off[j+1]<10 && off[j+2]-lit[j+2]<16)continue
      if(lit[j]+lit[j+1]<off[j]+off[j+1]-4)continue
    }
    const s=plates[assign(x,y)]
    if(!s)continue
    if(y>=78 && y<=84 && x>=148 && x<=150){
      const edge=Math.abs(y-81)
      const color=x===149 && edge<=1?[255,255,220]:[255,155+edge*15,8+edge*22]
      lit.set(color,j)
    }
    s.top=Math.min(y,s.top);s.bottom=Math.max(y,s.bottom);s.points.push(j)
  }
  const layers=plates.map(s=>{
    assert(s.points.length>0)
    const {x,w,top:y}=s,h=s.bottom-y+1
    const data=new Uint8ClampedArray(w*h*4)
    for(const j of s.points){
      const dx=j/4%W-x,dy=Math.floor(j/4/W)-y
      data.set(lit.subarray(j,j+4),4*(dy*w+dx))
    }
    const image=f.face.images.push(HW.fromRGBA(HW.ARGB8888,w,h,data,false))-1
    return {kind:'bar',x,y,w,h,image,source:sources.calorieRatio}
  })
  layers.push({kind:'bar',x:13,y:301,w:168,h:4,source:sources.calorieRatio,
    image:f.add(paint(168,4,g=>segmented(g,2,0,168,3.3,26,gold),3))})
  for(let i=0;i<layers.length;i+=5)f.widget({x:0,y:74,w:W,h:231},layers.slice(i,i+5))
}
function pool(f,images){
  const scenes=layout.pool.map(({art},phase)=>f.add(paint(W,H,g=>{
    g.drawImage(images[art],0,0,W,H)
    furniture(g,f,phase)
  },3),HW.RGB565))
  // Value 99 indexes the twelve two-hour periods beginning at 23:00.
  // Share picture references so that only four scenes occupy flash.
  const digits=[3,3,3,3,0,0,0,0,0,1,2,3].map(n=>scenes[n])
  f.layer(2,{kind:'digit',x:0,y:0,source:sources.period,digits})
}

// Use a second pass through the actual compiled picture table for the phone cover
// and wrist picker. Only these previews contain sample values.
function decode(face){
  const pictures=face.images.map(im=>paint(im.w,im.h,g=>{
    g.putImageData(new ImageData(HW.toRGBA(im),im.w,im.h),0,0)
  }))
  const layers=HW.readElements(face.layout,face.images,face.screen).filter(e=>e.kind!=='widget')
  function render({hour=13,minute=28,power=82,pulse=76,kcal=500,goal=500,temp=18}={}){
    const source={
      1:kcal,2:pulse,4:temp,9:power,54:Math.ceil(power/10),
      59:Math.floor(hour/10),60:hour%10,61:Math.floor(minute/10),62:minute%10,
      99:Math.floor((hour+1)%24/2),158:Math.min(1,kcal/goal),163:power/100
    }
    return paint(W,H,g=>{
      for(const e of layers){
        const {x,y,w,h}=e,v=source[e.source]
        if(e.kind==='image')g.drawImage(pictures[e.image],x,y)
        else if(e.kind==='digit')g.drawImage(pictures[e.digits[v]],x,y)
        else if(e.kind==='number'){
          const digits=String(v),width=pictures[e.image].width
          const left=x+e.anchor.x-Math.floor(digits.length*width/2)
          for(let i=0;i<digits.length;i++)g.drawImage(pictures[e.digits[+digits[i]]],left+i*width,y)
        }else if(e.kind==='text'){
          const color='rgb('+e.color.slice(0,3).join(',')+')'
          const str=String(v)
          label(g,str,x+w/2,y+h/2+6.4,18,Math.min(str.length*9.6,w),color,-.45)
        }else if(e.kind==='bar'){
          const size=Math.floor(w*v)
          if(size)g.drawImage(pictures[e.image],0,0,size,h,x,y,size,h)
        }else throw Error(e.kind)
      }
    })
  }
  return {render,layers}
}

// HWHD07: selected-picture layers cache one picture, combined numbers cache
// the full set. Count repeated uses of a layer even when they share pictures.
function budget(face) {
  const all=HW.readElements(face.layout,face.images,face.screen)
  const groups=HW.fields(face.layout).filter(d=>d.f===1).length
  const cost={image:76,text:132,digit:200,number:632,bar:104}
  let structure=2092+304*groups+20*face.images.length,cache=0
  const size=i=>face.images[i].raw.byteLength
  for(const l of all){
    if(l.kind==='widget'){structure+=292;continue}
    structure+=256+cost[l.kind]
    if(l.kind==='digit')cache+=Math.max(...l.digits.map(size))
    else if(l.kind==='number')cache+=l.digits.reduce((n,i)=>n+size(i),0)+8
    else if(l.image!=null)cache+=size(l.image)
  }
  return {structure,cache}
}
async function build(f,images){
  if(f.factory){
    clock(f)
    factory(f,images)
  }else{
    pool(f,images)
    clock(f)
  }
  data(f)
  const {face,id,title}=f
  const decoded=decode({...face,...HW.parseBin(HW.buildBin(face))})
  const preview=decoded.render(f.factory?{hour:13,minute:28}:{hour:7,minute:0})
  face.images[0]=pixels(resize(preview,126,238),HW.RGB565)
  const bin=HW.buildBin(face)
  const xml=Buffer.from(new TextDecoder().decode(face.entries.find(e=>e.name==='description.xml').data)
    .replace('<title-cn>'+id,'<title-cn>'+title).replaceAll('>me<','>Band<'))
  const cover=resize(preview,506,960)
  const files=[{name:'description.xml',data:xml},{name:'com.huawei.watchface',data:bin},
    {name:'preview/cover.jpg',data:cover.toBuffer('image/jpeg',94)},
    {name:'preview/icon_small.jpg',data:resize(preview,206,390).toBuffer('image/jpeg',94)}]
  const hashes=await Promise.all(files.map(x=>HW.sha256(x.data)))
  const hwt=await HW.writeZip([...files,{name:'hashCode',data:Buffer.from(hashes.join(','))}])
  const saved=await HW.openHwt(hwt)
  assert.deepEqual(HW.buildBin(saved),bin)
  const {layers,render}=decode(saved)
  const flash=face.images.reduce((s,im)=>s+HW.packedSize(im),0)
  const {structure,cache}=budget(saved)
  console.log(id,{hwt:hwt.length,payload:bin.length,flash,structure,cache,layers:layers.length,images:face.images.length})
  assert(layers.length<=25 && flash<=750*1024 && cache<=790*1024 && structure<=19*1024)
  assert(bin.length<=800*1024 && hwt.length<=800*1024 && face.layout.length<19000)
  assert(layers.every(e=>e.x>=0 && e.y>=0 && e.x+e.w<=W && e.y+e.h<=H))
  assert(face.images.every(im=>im.raw.length<=338*1024))
  for(const s of [1,2,4,9,54,59,60,61,62,163,f.factory?158:99])assert(layers.some(e=>e.source===s))
  const prefix=join(out,'Band-'+id)
  fs.writeFileSync(prefix+'.hwt',hwt)
  fs.writeFileSync(prefix+'-Preview.png',cover.toBuffer('image/png'))
  const cases=f.factory?[0,40,60,100].map(p=>({kcal:p*layout.sample.exampleGoalKcal/100}))
    :[7,17,19,21].map(hour=>({hour,minute:0}))
  cases.forEach((values,i)=>fs.writeFileSync(prefix+'-'+i+'.webp',render(values).toBuffer('image/webp',100)))
}
async function main(){
  fs.mkdirSync(out,{recursive:true})
  const images={}
  for(const name of [...layout.factory.heat,...layout.pool.map(p=>p.art)]){
    images[name]=await loadImage(join(__dirname,'watchface-art/endfield',name))
  }
  await build(await create('Frostworks','雪雾工厂',true),images)
  await build(await create('GlowPool','辉光池',false),images)
}
if(require.main===module)main().catch(e=>{console.error(e);process.exitCode=1})
module.exports={decode,budget}
