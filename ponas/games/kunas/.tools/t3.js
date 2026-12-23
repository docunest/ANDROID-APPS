// two workers: node t3.js 0|1
(async()=>{const w=+process.argv[2],L=await require('./lib').open(),C=require('./colors'),fs=require('fs');
 const full=[-345,345,-85,1650],meta={};let n=0;const mine=()=>(n++%3)===w;
 for(const k of ['skin','bones','muscles','vessels'])if(mine())await L.render('f/'+k+'.png',C.group(k),full,1.15,0,{ss:2});
 const org=['smegenys','sirdis','plauciai','kepenys','skrandis','plonoji','storoji','inkstai','pusle','bluznis','kasa','tulzis','trachea','stemple','diafragma'];
 for(const k of org)if(mine())await L.render('f/'+k+'.png',C.group(k),full,1.9,0,{ss:1.5});
 for(const k of ['kaukole','sonkauliai','stuburas','dubuo','slaunikaulis','zastikaulis','plastaka','peda','bicepsas','krutine','ketur','blauzda','pilvas','dantys'])if(mine())await L.render('f/'+k+'.png',C.group(k),full,1.15,0,{ss:2});
 const bb=f=>{const b=fs.readFileSync('bin/'+f+'.bin'),N=b.readUInt32LE(0),a=[1e9,1e9,1e9],z=[-1e9,-1e9,-1e9];for(let i=0;i<N;i++)for(let j=0;j<3;j++){const v=b.readFloatLE(8+(i*3+j)*4);a[j]=Math.min(a[j],v);z[j]=Math.max(z[j],v);}return[a,z];};
 for(const k of [...org.slice(0,14),'kaukole'])if(mine()){const it=C.group(k),a=[1e9,1e9,1e9],z=[-1e9,-1e9,-1e9];for(const[f]of it){const[p,q]=bb(f);for(let j=0;j<3;j++){a[j]=Math.min(a[j],p[j]);z[j]=Math.max(z[j],q[j]);}}
  const c=a.map((v,j)=>(v+z[j])/2),r=Math.max(Math.hypot(z[0]-a[0],z[1]-a[1])*.94,z[2]-a[2])/2*1.04;
  for(let i=0;i<12;i++)await L.render(`f/s_${k}_${i}.png`,it,[-r,r,-r,r],220/(2*r),i*Math.PI/6,{c,ss:2});}
 await L.close();})();
