#!/bin/bash
# Borra todo lo del compilador en la cuenta AWS de Butake: máquina spot, su pedido, disco, grupo, rol y bucket.
# Uso: AWS_PROFILE=butake-admin bash instalador/nube/borrar-compilador.sh   (baja antes la ISO que quieras guardar)
set -euo pipefail
# La cuenta AWS esperada va en instalador/nube/cuenta.local (no se sube a git): BUTAKE_CUENTA=123456789012
. "$(dirname "$0")/cuenta.local" 2>/dev/null || true
: "${BUTAKE_CUENTA:?Define BUTAKE_CUENTA en instalador/nube/cuenta.local}"
export AWS_REGION=us-east-1
test "$(aws sts get-caller-identity --query Account --output text)" = "$BUTAKE_CUENTA"
ROL=butake-tv-compilador; BUCKET=butake-tv-compilacion-$BUTAKE_CUENTA
for r in $(aws ec2 describe-spot-instance-requests --filters Name=tag:proyecto,Values=$ROL --query 'SpotInstanceRequests[?State!=`cancelled`].SpotInstanceRequestId' --output text); do aws ec2 cancel-spot-instance-requests --spot-instance-request-ids $r >/dev/null; done
ids=$(aws ec2 describe-instances --filters Name=tag:proyecto,Values=$ROL Name=instance-state-name,Values=pending,running,stopping,stopped --query 'Reservations[].Instances[].InstanceId' --output text)
if [ -n "$ids" ]; then aws ec2 terminate-instances --instance-ids $ids >/dev/null; aws ec2 wait instance-terminated --instance-ids $ids; fi
SG=$(aws ec2 describe-security-groups --filters Name=group-name,Values=$ROL --query 'SecurityGroups[0].GroupId' --output text)
[ "$SG" != None ] && aws ec2 delete-security-group --group-id $SG
aws iam remove-role-from-instance-profile --instance-profile-name $ROL --role-name $ROL 2>/dev/null || true
aws iam delete-instance-profile --instance-profile-name $ROL 2>/dev/null || true
aws iam detach-role-policy --role-name $ROL --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore 2>/dev/null || true
aws iam delete-role-policy --role-name $ROL --policy-name bucket-compilacion 2>/dev/null || true
aws iam delete-role --role-name $ROL 2>/dev/null || true
aws s3 rb s3://$BUCKET --force >/dev/null 2>&1 || true
echo "Compilador borrado"
