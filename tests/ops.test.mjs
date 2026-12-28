import test from 'node:test'
import assert from 'node:assert/strict'
import {csv,diffTables,explain} from '../src/operations.ts'
import {restore,initial} from '../src/model.ts'
import {modes} from '../src/transforms.ts'

test('CSV quotes formulas, untrusted headers, controls, embedded quotes and long numbers',()=>{
 const text=csv({columns:['=a','b','c'],rows:[['  +sample','a"b,c','9007199254740993'],[null,'next\nline','\t=demo']]})
 assert.equal(text,'\uFEFF"\'=a","b","c"\r\n"\'  +sample","a""b,c","\'9007199254740993"\r\nNULL,"next\nline","\'\t=demo"')
})
test('comparison distinguishes NULL from text and indexes from columns',()=>{
 const field={name:'k',kind:'字段',attributes:{COLUMN_DEFAULT:null,COLUMN_TYPE:'bigint'}}
 const idx={...field,kind:'索引'}
 const other={...field,attributes:{COLUMN_TYPE:'bigint',COLUMN_DEFAULT:'NULL'}}
 const changes=diffTables([field,idx],[other,{...field,name:'id'}])
 assert.deepEqual(changes.map(d=>d.change),['变更','移除','新增'])
 assert.deepEqual(changes[0].fields,['COLUMN_DEFAULT'])
 assert.equal(diffTables([field],[field])[0].change,'相同')
})
test('plan hints read named columns and skip efficient lookups',()=>{
 const hints=explain({columns:['Extra','type','table','rows'],rows:[['Using temporary; Using filesort','ALL','orders','500'],[null,'const','items','1']]})
 assert.equal(hints.length,1)
 for(const term of ['orders','全表扫描','500','临时表','排序'])assert.ok(hints[0].includes(term))
})
test('script backups preserve old data and reject duplicate IDs and unsupported language',()=>{
 const w=initial()
 const read=()=>restore(JSON.stringify(w),Object.keys(modes))
 assert.deepEqual(read(),w)
 const item={id:'one',title:'daily',language:'sql',body:'SELECT 1',updated:123}
 w.scripts=[item]
 assert.deepEqual(read(),w)
 w.scripts=[item,item];assert.throws(read)
 w.scripts=[{...item,language:'invalid'}];assert.throws(read)
 w.scripts=[{...item,body:'a'.repeat(12001)}];assert.throws(read)
})
