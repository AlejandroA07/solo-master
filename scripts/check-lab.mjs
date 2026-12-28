#!/usr/bin/env node

const checkpoint = process.argv[2];
const portText = process.env.SOLOMASTER_PORT || '8090';
const port = Number(portText);

if (process.argv.length !== 3 || !['alert', 'report'].includes(checkpoint)) {
  console.error('Use node scripts/check-lab.mjs alert or node scripts/check-lab.mjs report.');
  process.exitCode = 2;
} else if (!/^\d{1,5}$/.test(portText) || port < 1 || port > 65535) {
  console.error('SOLOMASTER_PORT must be a port number between 1 and 65535.');
  process.exitCode = 2;
} else {
  try {
    const response = await fetch(
      `http://127.0.0.1:${port}/learning/api/labs/overnight-jobs/check/${checkpoint}`,
      {
        method: 'POST',
        headers: { 'X-Solo-Master': '1' },
        body: '',
        redirect: 'error',
        signal: AbortSignal.timeout(6000),
      },
    );
    if (!response.ok) {
      console.error(`The checker request failed (HTTP ${response.status}). Check the Solo Master app and retry.`);
      process.exitCode = 2;
    } else {
      const { filename, changed, outcome } = await response.json();
      console.log(`${filename}: ${outcome.message}`);
      for (const scenario of outcome.scenarios) {
        console.log(`- ${scenario.name}: ${scenario.message}`);
      }
      if (changed) console.log('The file has changed since this check.');
      process.exitCode = outcome.status === 'passed' ? 0 : 1;
    }
  } catch {
    console.error(`Couldn't reach Solo Master on port ${port}. Start it with ./gradlew bootRun and retry.`);
    process.exitCode = 2;
  }
}
