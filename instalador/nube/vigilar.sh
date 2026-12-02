#!/bin/bash
# En el Mac: espera a que termine la descarga del código y lanza la compilación; luego espera la ISO.
export AWS_PROFILE=butake-admin AWS_REGION=us-east-1
I=i-0af68355f0c5e77ed
run() { local c; c=$(aws ssm send-command --instance-ids $I --document-name AWS-RunShellScript --parameters "commands=[\"$1\"]" --query Command.CommandId --output text) || return 1; sleep 8; aws ssm get-command-invocation --command-id $c --instance-id $I --query StandardOutputContent --output text; }
fase=${1:-sync}
while :; do
  st=$(aws ec2 describe-instances --instance-ids $I --query 'Reservations[0].Instances[0].State.Name' --output text 2>/dev/null)
  if [ "$st" != running ]; then echo "$(date +%H:%M) máquina: $st"; exit 2; fi
  if [ $fase = sync ]; then
    out=$(run "grep -c SINCRONIZADO /home/ubuntu/sync.log; systemctl is-active butake-sync; tail -c 300 /home/ubuntu/sync.log | tail -1")
    if echo "$out" | head -1 | grep -q '^1'; then
      echo "$(date +%H:%M) descarga completa; lanzo compilación"
      run "systemctl reset-failed butake-build 2>/dev/null; systemd-run --unit=butake-build --uid=ubuntu --setenv=HOME=/home/ubuntu bash -c '/home/ubuntu/compilar.sh > /home/ubuntu/build.log 2>&1'; sleep 2; systemctl is-active butake-build"
      fase=build
    elif echo "$out" | sed -n 2p | grep -qE 'failed|inactive'; then echo "$(date +%H:%M) descarga falló:"; echo "$out"; exit 1; fi
  else
    out=$(run "grep -E 'COMPILADO|FAILED|error:' /home/ubuntu/build.log | tail -3; systemctl is-active butake-build; tail -c 200 /home/ubuntu/build.log | tail -1")
    if echo "$out" | grep -q COMPILADO; then echo "$(date +%H:%M) $out"; exit 0; fi
    if echo "$out" | grep -qE '^(failed|inactive)$'; then echo "$(date +%H:%M) compilación falló:"; echo "$out"; exit 1; fi
  fi
  sleep 120
done
