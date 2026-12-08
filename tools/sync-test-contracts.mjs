import {readFileSync, writeFileSync, mkdirSync, copyFileSync} from 'node:fs';
import {resolve, dirname} from 'node:path';
import {fileURLToPath} from 'node:url';
const [source, commit] = process.argv.slice(2);
if (!source || !/^[a-f0-9]{40}$/.test(commit ?? '')) throw Error('Usage: node tools/sync-test-contracts.mjs <contracts/v1> <source-commit-40hex>');
const root = fileURLToPath(new URL('../src/test/resources/contracts/v1/', import.meta.url));
const names = new Set(['opportunity.search','opportunity.get','prep.request','proposal.list','proposal.get','proposal.decide','team.scrum_draft','company.status','evidence.ai_usage','portfolio.experience_search','portfolio.build','portfolio.preview','factory.status','factory.pause','team.tasks','review.results','task.resume','task.stop']);
const catalog = JSON.parse(readFileSync(resolve(source,'commands/catalog.json'),'utf8'));
const keys = ['name','inputSchema','scopes','transport','confirmation','effect','availability'];
const commands = catalog.commands.filter(command => names.has(command.name)).map(command => Object.fromEntries(keys.filter(key => Object.hasOwn(command,key)).map(key => [key,command[key]])));
if (commands.length !== names.size) throw Error('Missing consumed command');
function write(relative, value) { const path = resolve(root, relative); mkdirSync(dirname(path),{recursive:true}); writeFileSync(path,JSON.stringify(value,null,2)+'\n'); }
write('commands/catalog.json',{schemaVersion:catalog.schemaVersion,commands});
for (const fixture of ['fixtures/valid/opportunity/revision-1.json','fixtures/valid/planning-kit/d26.json','fixtures/valid/command-io/scrum-result.json']) {
  const target = resolve(root,fixture); mkdirSync(dirname(target),{recursive:true}); copyFileSync(resolve(source,fixture),target);
}
write('provenance.json',{repository:'https://github.com/guinyoon/career-on',commit,sourceDirectory:'contracts/v1',catalogProjection:keys,fixtures:['fixtures/valid/opportunity/revision-1.json','fixtures/valid/planning-kit/d26.json','fixtures/valid/command-io/scrum-result.json']});
console.log(`Updated ${commands.length}-command test projection and three synthetic fixtures; no runtime contract configuration changed`);
