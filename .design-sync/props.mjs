// Regenerates `dtsPropsFor` in config.json from the TypeScript types: the first parameter of each exported
// component in web/src/ui. Run after a build (it reads ds-bundle/.ds-build-meta.json and scratch/names.json):
//   node --import ./.ds-sync/node_modules/ts-morph/... or from .ds-sync: NODE_PATH=.ds-sync/node_modules node .design-sync/props.mjs

import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
import { Project, TypeFormatFlags, Node } from 'ts-morph';
const ROOT = fileURLToPath(new URL('../', import.meta.url));
import { readFileSync, writeFileSync } from 'node:fs';
const cfgPath=join(ROOT, '.design-sync/config.json');
const cfg=JSON.parse(readFileSync(cfgPath,'utf8'));
const meta=JSON.parse(readFileSync(join(ROOT, 'ds-bundle/.ds-build-meta.json'),'utf8'));
const names=JSON.parse(readFileSync(join(ROOT, '.design-sync/scratch/names.json'),'utf8'));
const proj=new Project({tsConfigFilePath:join(ROOT, 'web/tsconfig.app.json'), skipAddingFilesFromTsConfig:false});
const out={};
for (const sf of proj.getSourceFiles()) {
  const p=sf.getFilePath(); if(!p.includes('/web/src/ui/')||/test|browser/.test(p)) continue;
  for (const [name, decls] of sf.getExportedDeclarations()) {
    if(!names.includes(name)||out[name]) continue;
    const d=decls[0]; let fnType=null;
    const t=d.getType();
    const sig=t.getCallSignatures()[0];
    if(!sig) continue;
    const prm=sig.getParameters()[0]; if(!prm){out[name]='';continue;}
    const pt=prm.getTypeAtLocation(d);
    const props=pt.getProperties().filter(x=>!x.getName().startsWith('aria-')||false);
    out[name]=props.map(pr=>{
      const decl=pr.getValueDeclaration()??pr.getDeclarations()[0];
      const ty=pr.getTypeAtLocation(d).getText(d,TypeFormatFlags.NoTruncation|TypeFormatFlags.UseAliasDefinedOutsideCurrentScope);
      const opt=pr.isOptional();
      let doc=''; try{ doc=(decl&&Node.isJSDocable(decl))?decl.getJsDocs().map(j=>j.getDescription().trim()).join(' ').replace(/\s+/g,' '):'';}catch{}
      return (doc?'/** '+doc+' */ ':'')+pr.getName()+(opt?'?':'')+': '+ty.replace(/import\([^)]*\)\./g,'');
    }).join('; ');
  }
}
writeFileSync(join(ROOT, '.design-sync/scratch/props.json'),JSON.stringify(out,null,1));
console.log(Object.keys(out).length, names.filter(n=>!(n in out)));
