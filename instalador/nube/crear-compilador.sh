#!/bin/bash
# Crea la máquina temporal que compila Butake OS (Android 16 TV) en la cuenta AWS de Butake.
# Uso: AWS_PROFILE=butake-admin bash instalador/nube/crear-compilador.sh
# Todo queda etiquetado proyecto=butake-tv-compilador para encontrarlo y borrarlo con borrar-compilador.sh.
set -euo pipefail
# La cuenta AWS esperada va en instalador/nube/cuenta.local (no se sube a git): BUTAKE_CUENTA=123456789012
. "$(dirname "$0")/cuenta.local" 2>/dev/null || true
: "${BUTAKE_CUENTA:?Define BUTAKE_CUENTA en instalador/nube/cuenta.local}"
export AWS_REGION=us-east-1
CUENTA=$(aws sts get-caller-identity --query Account --output text)
test "$CUENTA" = "$BUTAKE_CUENTA"
ROL=butake-tv-compilador
BUCKET=butake-tv-compilacion-$CUENTA
TAG='Key=proyecto,Value=butake-tv-compilador'
TIPO=${TIPO:-m7i.8xlarge}

# Rol: Systems Manager (sin puertos abiertos) y su propio bucket, nada más
if ! aws iam get-role --role-name $ROL >/dev/null 2>&1; then
  aws iam create-role --role-name $ROL --tags $TAG --assume-role-policy-document '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"ec2.amazonaws.com"},"Action":"sts:AssumeRole"}]}' >/dev/null
  aws iam attach-role-policy --role-name $ROL --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore
  aws iam put-role-policy --role-name $ROL --policy-name bucket-compilacion --policy-document "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\",\"Action\":[\"s3:GetObject\",\"s3:PutObject\",\"s3:ListBucket\"],\"Resource\":[\"arn:aws:s3:::$BUCKET\",\"arn:aws:s3:::$BUCKET/*\"]}]}"
  aws iam create-instance-profile --instance-profile-name $ROL --tags $TAG >/dev/null
  aws iam add-role-to-instance-profile --instance-profile-name $ROL --role-name $ROL
  sleep 15
fi

# Bucket privado para pasar archivos Mac <-> máquina; se vacía solo a los 14 días
if ! aws s3api head-bucket --bucket $BUCKET 2>/dev/null; then
  aws s3api create-bucket --bucket $BUCKET >/dev/null
  aws s3api put-public-access-block --bucket $BUCKET --public-access-block-configuration BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
  aws s3api put-bucket-tagging --bucket $BUCKET --tagging "TagSet=[{Key=proyecto,Value=butake-tv-compilador}]"
  aws s3api put-bucket-lifecycle-configuration --bucket $BUCKET --lifecycle-configuration '{"Rules":[{"ID":"caduca","Status":"Enabled","Filter":{},"Expiration":{"Days":14}}]}'
fi

# Grupo de seguridad sin ninguna entrada
VPC=$(aws ec2 describe-vpcs --filters Name=isDefault,Values=true --query 'Vpcs[0].VpcId' --output text)
SG=$(aws ec2 describe-security-groups --filters Name=group-name,Values=$ROL Name=vpc-id,Values=$VPC --query 'SecurityGroups[0].GroupId' --output text)
if [ "$SG" = None ]; then
  SG=$(aws ec2 create-security-group --group-name $ROL --description "Compilador Butake OS, sin entradas" --vpc-id $VPC --tag-specifications "ResourceType=security-group,Tags=[{$TAG}]" --query GroupId --output text)
fi

AMI=$(aws ssm get-parameter --name /aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id --query Parameter.Value --output text)
# Spot persistente: si AWS la interrumpe se detiene (no se borra) y el disco se conserva.
# Apagado de seguridad: 10 h después de cada arranque se detiene sola (ver preparar.sh).
aws ec2 run-instances --image-id $AMI --instance-type $TIPO \
  --iam-instance-profile Name=$ROL --security-group-ids $SG \
  --metadata-options HttpTokens=required,HttpEndpoint=enabled \
  --instance-market-options 'MarketType=spot,SpotOptions={SpotInstanceType=persistent,InstanceInterruptionBehavior=stop}' \
  --instance-initiated-shutdown-behavior stop \
  --block-device-mappings 'DeviceName=/dev/sda1,Ebs={VolumeSize=700,VolumeType=gp3,Iops=6000,Throughput=500,DeleteOnTermination=true,Encrypted=true}' \
  --user-data file://$(dirname "$0")/preparar.sh \
  --tag-specifications "ResourceType=instance,Tags=[{$TAG},{Key=Name,Value=butake-tv-compilador}]" "ResourceType=volume,Tags=[{$TAG}]" "ResourceType=spot-instances-request,Tags=[{$TAG}]" \
  --query 'Instances[0].InstanceId' --output text
