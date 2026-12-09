variable "tenancy_ocid" {
  type      = string
  sensitive = true
}
variable "user_ocid" {
  type      = string
  sensitive = true
}
variable "api_key_fingerprint" {
  type      = string
  sensitive = true
}
variable "api_private_key_path" {
  type      = string
  sensitive = true
}
variable "region" {
  type = string
}
variable "compartment_ocid" {
  type      = string
  sensitive = true
}
variable "availability_domain" {
  type = string
}
variable "ubuntu_arm64_image_ocid" {
  description = "OCID do Ubuntu Server ARM64 vigente na região escolhida; confirmar na Console antes do plan."
  type        = string
  sensitive   = true
}
variable "ssh_public_key_path" {
  type = string
}
variable "admin_cidr" {
  description = "CIDR restrito para SSH (IP fixo /32 ou VPN). Não use 0.0.0.0/0."
  type        = string
  validation {
    condition     = var.admin_cidr != "0.0.0.0/0" && var.admin_cidr != "::/0"
    error_message = "O acesso SSH precisa ser restrito a um CIDR administrativo."
  }
}
variable "public_web_ingress_enabled" {
  description = "Desabilitado por padrão para homologação privada por túnel SSH; habilitar somente após autorização de publicação."
  type        = bool
  default     = false
}
variable "smtp_egress_enabled" {
  description = "Desabilitado por padrão para impedir envio externo durante homologação privada."
  type        = bool
  default     = false
}
variable "instance_ocpus" {
  type    = number
  default = 2
  validation {
    condition     = var.instance_ocpus >= 1 && var.instance_ocpus <= 2
    error_message = "O padrão free-only limita esta configuração a até 2 OCPUs A1."
  }
}
variable "instance_memory_gb" {
  type    = number
  default = 12
  validation {
    condition     = var.instance_memory_gb >= 6 && var.instance_memory_gb <= 12
    error_message = "O padrão free-only limita esta configuração a até 12 GB A1."
  }
}
variable "boot_volume_gb" {
  type    = number
  default = 50
  validation {
    condition     = var.boot_volume_gb >= 50 && var.boot_volume_gb <= 200
    error_message = "O boot volume deve respeitar os limites do Block Volume."
  }
}
variable "data_volume_gb" {
  type    = number
  default = 100
  validation {
    condition     = var.data_volume_gb >= 50 && var.data_volume_gb <= 150
    error_message = "O volume adicional está limitado a 150 GB no perfil free-only padrão."
  }
}
variable "create_private_backup_bucket" {
  description = "Desabilitado por padrão; habilitar somente após confirmar cota Object Storage e política de retenção."
  type        = bool
  default     = false
}
variable "object_storage_namespace" {
  type    = string
  default = ""
}
variable "backup_bucket_name" {
  type    = string
  default = "licitahub-encrypted-backups"
}
variable "backup_retention_days" {
  type    = number
  default = 30
  validation {
    condition     = var.backup_retention_days >= 7 && var.backup_retention_days <= 180
    error_message = "A retenção Object Storage deve ficar entre 7 e 180 dias para controlar a cota."
  }
}

locals {
  vcn_cidr    = "10.42.0.0/16"
  subnet_cidr = "10.42.1.0/24"
}

check "free_block_volume_budget" {
  assert {
    condition     = var.boot_volume_gb + var.data_volume_gb <= 200
    error_message = "Boot e data volumes somados devem permanecer dentro do total gratuito documentado de 200 GB."
  }
}

check "backup_bucket_namespace" {
  assert {
    condition     = !var.create_private_backup_bucket || length(trimspace(var.object_storage_namespace)) > 0
    error_message = "Informe o namespace Object Storage manualmente antes de habilitar o bucket."
  }
}
