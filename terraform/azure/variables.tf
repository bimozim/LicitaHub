variable "subscription_id" {
  description = "Subscription ID do Azure; não é uma credencial, mas mantenha-o fora de exemplos públicos."
  type        = string
}

variable "location" {
  description = "Região validada para cota e custo; capacidade física ainda depende da alocação Azure."
  type        = string
  default     = "spaincentral"
  validation {
    condition     = length(trimspace(var.location)) > 0
    error_message = "Escolha uma região após conferir cota, capacidade e preços da assinatura."
  }
}

variable "name_prefix" {
  description = "Prefixo curto e globalmente seguro para nomes de recursos."
  type        = string
  default     = "licitahub"
  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{2,15}$", var.name_prefix))
    error_message = "Use de 3 a 16 caracteres minúsculos, números ou hífens; comece com letra."
  }
}

variable "admin_username" {
  type    = string
  default = "licitahubadmin"
}

variable "admin_ssh_public_key" {
  description = "Chave pública SSH (nunca a chave privada)."
  type        = string
  sensitive   = true
  validation {
    condition     = can(regex("^(ssh-ed25519|ssh-rsa) [A-Za-z0-9+/=]+", trimspace(var.admin_ssh_public_key)))
    error_message = "Informe uma chave pública OpenSSH ed25519 ou RSA válida."
  }
}

variable "ssh_admin_cidr" {
  description = "IPv4 administrativo autorizado, estritamente /32."
  type        = string
  validation {
    condition     = can(regex("^([0-9]{1,3}\\.){3}[0-9]{1,3}/32$", var.ssh_admin_cidr)) && can(cidrhost(var.ssh_admin_cidr, 0))
    error_message = "O SSH deve ser restrito ao IPv4 autorizado no formato a.b.c.d/32."
  }
}

variable "vnet_address_space" {
  type    = string
  default = "10.60.0.0/16"
}

variable "subnet_address_prefix" {
  type    = string
  default = "10.60.1.0/24"
}

variable "vm_size" {
  description = "SKU candidato x86_64 com 16 GiB; confirme novamente quota, preço e capacidade antes do provisionamento."
  type        = string
  default     = "Standard_E2_v4"
  validation {
    condition     = length(trimspace(var.vm_size)) > 0
    error_message = "Informe um SKU de VM disponível na região e assinatura escolhidas."
  }
}

variable "ubuntu_image_version" {
  description = "Versão exata da imagem Canonical Ubuntu Server 24.04, consultada para a região antes do plan."
  type        = string
  validation {
    condition     = length(trimspace(var.ubuntu_image_version)) > 0 && lower(var.ubuntu_image_version) != "latest"
    error_message = "Informe a versão exata da imagem 24.04 para manter builds reproduzíveis; latest não é permitido."
  }
}

variable "os_disk_size_gb" {
  type    = number
  default = 64
  validation {
    condition     = var.os_disk_size_gb >= 64 && var.os_disk_size_gb <= 256
    error_message = "O disco do sistema deve ter entre 64 e 256 GiB."
  }
}

variable "data_disk_size_gb" {
  type    = number
  default = 128
  validation {
    condition     = var.data_disk_size_gb >= 64 && var.data_disk_size_gb <= 1024
    error_message = "O disco persistente deve ter entre 64 e 1024 GiB; revise o custo antes de alterar."
  }
}

variable "managed_disk_sku" {
  type    = string
  default = "StandardSSD_LRS"
  validation {
    condition     = contains(["Standard_LRS", "StandardSSD_LRS", "Premium_LRS"], var.managed_disk_sku)
    error_message = "Use um tipo de Managed Disk compatível explicitamente listado."
  }
}

variable "public_web_ingress_enabled" {
  description = "Libera HTTP/HTTPS somente após aprovação separada de exposição pública."
  type        = bool
  default     = false
}

variable "smtp_egress_enabled" {
  description = "Libera submissão SMTP somente após aprovação e configuração do relay."
  type        = bool
  default     = false
}

variable "enable_native_vm_shutdown_schedule" {
  description = "Habilita auto-shutdown nativo de VM comum via Microsoft.DevTestLab/schedules. Requer preflight explícito e região listada como suportada."
  type        = bool
  default     = false
}

variable "enable_vm_self_deallocation" {
  description = "Instala o timer fail-closed de auto-desalocação via IMDS; habilite somente após homologação privada."
  type        = bool
  default     = false
}

variable "vm_self_deallocation_preflight_passed" {
  description = "Confirma homologação privada de IMDS, RBAC, backup e PowerState/deallocated; obrigatório para abrir ingress público."
  type        = bool
  default     = false
}

variable "public_ingress_guard_preflight_passed" {
  description = "Confirma teste do guard do host: bloqueio anterior ao DNAT, clock, saúde Compose e isolamento IMDS; obrigatório com HTTP/HTTPS públicos."
  type        = bool
  default     = false
}


variable "native_shutdown_schedule_preflight_passed" {
  description = "Confirma que provider, região, política da assinatura e desalocação real do schedule foram homologados antes de habilitá-lo."
  type        = bool
  default     = false
}

variable "enable_blob_backups" {
  description = "Cria Blob privado opcional e concede escrita à identidade gerenciada da VM. Gera cobrança de armazenamento/operações."
  type        = bool
  default     = false
}

variable "backup_admin_cidr" {
  description = "IPv4 /32 do operador Terraform, temporariamente autorizado a criar o container Blob pela rede de dados. Obrigatório apenas com enable_blob_backups=true."
  type        = string
  default     = ""
  validation {
    condition     = var.backup_admin_cidr == "" || (can(regex("^([0-9]{1,3}\\.){3}[0-9]{1,3}/32$", var.backup_admin_cidr)) && can(cidrhost(var.backup_admin_cidr, 0)))
    error_message = "Informe o IPv4 autorizado no formato a.b.c.d/32 ou deixe vazio se Blob estiver desabilitado."
  }
}

variable "backup_storage_account_name" {
  description = "Nome global único (3–24 letras minúsculas e números), obrigatório quando Blob estiver habilitado."
  type        = string
  default     = ""
  validation {
    condition     = var.backup_storage_account_name == "" || can(regex("^[a-z0-9]{3,24}$", var.backup_storage_account_name))
    error_message = "O Storage Account deve conter de 3 a 24 letras minúsculas ou números."
  }
}

variable "backup_container_name" {
  type    = string
  default = "licitahub-backups"
  validation {
    condition     = can(regex("^[a-z0-9](?:[a-z0-9-]{1,61}[a-z0-9])$", var.backup_container_name))
    error_message = "Informe um nome de container Blob válido."
  }
}

variable "tags" {
  type = map(string)
  default = {
    application = "licitahub"
    purpose     = "portfolio-homologation"
  }
}
