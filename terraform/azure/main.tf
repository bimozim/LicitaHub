locals {
  vm_name = "${var.name_prefix}-vm"
}

data "azurerm_subscription" "current" {}

resource "azurerm_resource_group" "licitahub" {
  name     = "${var.name_prefix}-rg"
  location = var.location
  tags     = var.tags
}

resource "azurerm_virtual_network" "licitahub" {
  name                = "${var.name_prefix}-vnet"
  location            = azurerm_resource_group.licitahub.location
  resource_group_name = azurerm_resource_group.licitahub.name
  address_space       = [var.vnet_address_space]
  tags                = var.tags
}

resource "azurerm_network_security_group" "licitahub" {
  name                = "${var.name_prefix}-nsg"
  location            = azurerm_resource_group.licitahub.location
  resource_group_name = azurerm_resource_group.licitahub.name
  tags                = var.tags
}

resource "azurerm_network_security_rule" "ssh_admin" {
  name                        = "ssh-authorized-ip-only"
  priority                    = 100
  direction                   = "Inbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "22"
  source_address_prefix       = var.ssh_admin_cidr
  destination_address_prefix  = "*"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
  description                 = "SSH por chave, restrito ao IPv4 administrativo /32."
}

resource "azurerm_network_security_rule" "http" {
  count                       = var.public_web_ingress_enabled ? 1 : 0
  name                        = "http-web-approved"
  priority                    = 110
  direction                   = "Inbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "80"
  source_address_prefix       = "Internet"
  destination_address_prefix  = "*"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name

  lifecycle {
    precondition {
      condition     = !var.public_web_ingress_enabled || (var.enable_vm_self_deallocation && var.vm_self_deallocation_preflight_passed && var.public_ingress_guard_preflight_passed)
      error_message = "Ingress web público exige auto-desalocação e firewall de host homologados em VM privada."
    }
  }
}

resource "azurerm_network_security_rule" "https" {
  count                       = var.public_web_ingress_enabled ? 1 : 0
  name                        = "https-web-approved"
  priority                    = 111
  direction                   = "Inbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "443"
  source_address_prefix       = "Internet"
  destination_address_prefix  = "*"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name

  lifecycle {
    precondition {
      condition     = !var.public_web_ingress_enabled || (var.enable_vm_self_deallocation && var.vm_self_deallocation_preflight_passed && var.public_ingress_guard_preflight_passed)
      error_message = "Ingress web público exige auto-desalocação e firewall de host homologados em VM privada."
    }
  }
}

# Restricted outbound needed for OS/container updates, time and HTTPS APIs.
# Azure platform DNS and IMDS are provided through host virtual IPs and are not
# filtered by NSGs by default. Explicit service-tag rules are only needed to deny
# those endpoints; Azure rejects Allow rules for those tags. Container access to
# IMDS is restricted separately by the host network guard.
resource "azurerm_network_security_rule" "egress_https" {
  name                        = "egress-https"
  priority                    = 200
  direction                   = "Outbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "443"
  source_address_prefix       = "*"
  destination_address_prefix  = "Internet"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
}

resource "azurerm_network_security_rule" "egress_http" {
  name                        = "egress-http-updates"
  priority                    = 210
  direction                   = "Outbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "80"
  source_address_prefix       = "*"
  destination_address_prefix  = "Internet"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
}

resource "azurerm_network_security_rule" "egress_ntp" {
  name                        = "egress-ntp"
  priority                    = 230
  direction                   = "Outbound"
  access                      = "Allow"
  protocol                    = "Udp"
  source_port_range           = "*"
  destination_port_range      = "123"
  source_address_prefix       = "*"
  destination_address_prefix  = "Internet"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
}

resource "azurerm_network_security_rule" "egress_smtp" {
  count                       = var.smtp_egress_enabled ? 1 : 0
  name                        = "egress-smtp-approved"
  priority                    = 240
  direction                   = "Outbound"
  access                      = "Allow"
  protocol                    = "Tcp"
  source_port_range           = "*"
  destination_port_range      = "587"
  source_address_prefix       = "*"
  destination_address_prefix  = "Internet"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
}

resource "azurerm_network_security_rule" "deny_other_egress" {
  name                        = "deny-other-outbound"
  priority                    = 4096
  direction                   = "Outbound"
  access                      = "Deny"
  protocol                    = "*"
  source_port_range           = "*"
  destination_port_range      = "*"
  source_address_prefix       = "*"
  destination_address_prefix  = "*"
  resource_group_name         = azurerm_resource_group.licitahub.name
  network_security_group_name = azurerm_network_security_group.licitahub.name
  description                 = "Deny unmatched outbound traffic after explicit service rules."
}

resource "azurerm_subnet" "licitahub" {
  name                 = "${var.name_prefix}-subnet"
  resource_group_name  = azurerm_resource_group.licitahub.name
  virtual_network_name = azurerm_virtual_network.licitahub.name
  address_prefixes     = [var.subnet_address_prefix]
  dynamic "service_endpoint" {
    for_each = var.enable_blob_backups ? ["Microsoft.Storage"] : []
    content {
      service = service_endpoint.value
    }
  }
}

resource "azurerm_subnet_network_security_group_association" "licitahub" {
  subnet_id                 = azurerm_subnet.licitahub.id
  network_security_group_id = azurerm_network_security_group.licitahub.id
}

resource "azurerm_public_ip" "licitahub" {
  name                = "${var.name_prefix}-pip"
  location            = azurerm_resource_group.licitahub.location
  resource_group_name = azurerm_resource_group.licitahub.name
  allocation_method   = "Static"
  sku                 = "Standard"
  tags                = var.tags
}

resource "azurerm_network_interface" "licitahub" {
  name                = "${var.name_prefix}-nic"
  location            = azurerm_resource_group.licitahub.location
  resource_group_name = azurerm_resource_group.licitahub.name
  ip_configuration {
    name                          = "primary"
    subnet_id                     = azurerm_subnet.licitahub.id
    private_ip_address_allocation = "Dynamic"
    public_ip_address_id          = azurerm_public_ip.licitahub.id
  }
  tags = var.tags
}

resource "azurerm_linux_virtual_machine" "licitahub" {
  name                            = local.vm_name
  computer_name                   = local.vm_name
  location                        = azurerm_resource_group.licitahub.location
  resource_group_name             = azurerm_resource_group.licitahub.name
  size                            = var.vm_size
  admin_username                  = var.admin_username
  disable_password_authentication = true
  network_interface_ids           = [azurerm_network_interface.licitahub.id]
  custom_data = base64encode(templatefile("${path.module}/../../deploy/server/azure-cloud-init.yaml.tftpl", {
    admin_cidr                        = var.ssh_admin_cidr
    systemd_compose_unit              = file("${path.module}/../../deploy/systemd/azure/licitahub-compose.service")
    private_homologation_systemd_unit = file("${path.module}/../../deploy/systemd/azure/licitahub-private-homologation.service")
    vm_lifecycle_script               = file("${path.module}/../../deploy/scripts/azure-vm-lifecycle.py")
    vm_network_guard_script           = file("${path.module}/../../deploy/scripts/azure-vm-network-guard.py")
    vm_network_guard_systemd_unit     = file("${path.module}/../../deploy/systemd/azure/licitahub-network-guard.service")
    vm_network_guard_systemd_timer    = file("${path.module}/../../deploy/systemd/azure/licitahub-network-guard.timer")
    docker_network_lockdown_dropin    = file("${path.module}/../../deploy/systemd/azure/docker-network-lockdown.conf")
    vm_deallocate_systemd_unit        = file("${path.module}/../../deploy/systemd/licitahub-vm-deallocate.service")
    vm_deallocate_systemd_timer       = file("${path.module}/../../deploy/systemd/licitahub-vm-deallocate.timer")
    backup_systemd_unit               = file("${path.module}/../../deploy/systemd/azure/licitahub-backup.service")
    azure_backup_systemd_timer        = file("${path.module}/../../deploy/systemd/azure/licitahub-backup.timer")
  }))
  tags = var.tags

  admin_ssh_key {
    username   = var.admin_username
    public_key = trimspace(var.admin_ssh_public_key)
  }

  identity { type = "SystemAssigned" }

  source_image_reference {
    publisher = "Canonical"
    offer     = "ubuntu-24_04-lts"
    sku       = "server"
    version   = var.ubuntu_image_version
  }

  os_disk {
    name                 = "${var.name_prefix}-os"
    caching              = "ReadWrite"
    storage_account_type = var.managed_disk_sku
    disk_size_gb         = var.os_disk_size_gb
  }

  boot_diagnostics {}

  lifecycle {
    prevent_destroy = true
  }
}

# Runtime identity is limited to reading this VM's power state and deallocating
# only this VM. The controller is opt-in until its private-cloud preflight passes.
resource "azurerm_role_definition" "vm_self_deallocation" {
  count       = var.enable_vm_self_deallocation ? 1 : 0
  name        = "${var.name_prefix}-vm-self-deallocate"
  scope       = data.azurerm_subscription.current.id
  description = "Read power state and deallocate only the LicitaHub VM."

  permissions {
    actions = [
      "Microsoft.Compute/virtualMachines/read",
      "Microsoft.Compute/virtualMachines/instanceView/read",
      "Microsoft.Compute/virtualMachines/deallocate/action",
    ]
    not_actions      = []
    data_actions     = []
    not_data_actions = []
  }

  assignable_scopes = [data.azurerm_subscription.current.id]
}

resource "azurerm_role_assignment" "vm_self_deallocation" {
  count              = var.enable_vm_self_deallocation ? 1 : 0
  scope              = azurerm_linux_virtual_machine.licitahub.id
  role_definition_id = azurerm_role_definition.vm_self_deallocation[0].role_definition_resource_id
  principal_id       = azurerm_linux_virtual_machine.licitahub.identity[0].principal_id
  principal_type     = "ServicePrincipal"
}

resource "azurerm_managed_disk" "persistent_data" {
  name                 = "${var.name_prefix}-data"
  location             = azurerm_resource_group.licitahub.location
  resource_group_name  = azurerm_resource_group.licitahub.name
  storage_account_type = var.managed_disk_sku
  create_option        = "Empty"
  disk_size_gb         = var.data_disk_size_gb
  tags                 = var.tags
  lifecycle { prevent_destroy = true }
}

resource "azurerm_virtual_machine_data_disk_attachment" "persistent_data" {
  managed_disk_id    = azurerm_managed_disk.persistent_data.id
  virtual_machine_id = azurerm_linux_virtual_machine.licitahub.id
  lun                = 0
  caching            = "ReadWrite"
}

# Native shutdown schedule for a regular Azure VM (no DevTest Lab required).
# Spain Central is currently absent from Microsoft.DevTestLab/schedules metadata;
# validation blocks enabling this resource for the selected region.
# Provider registration, regional support and actual Deallocated state require
# a separate, authorized preflight before this opt-in can be enabled.
resource "azurerm_dev_test_global_vm_shutdown_schedule" "daily" {
  count = var.enable_native_vm_shutdown_schedule ? 1 : 0

  location              = azurerm_resource_group.licitahub.location
  virtual_machine_id    = azurerm_linux_virtual_machine.licitahub.id
  daily_recurrence_time = "2000"
  timezone              = "Central Brazilian Standard Time"
  enabled               = true
  tags                  = var.tags

  notification_settings {
    enabled = false
  }

  lifecycle {
    precondition {
      condition     = var.native_shutdown_schedule_preflight_passed
      error_message = "A agenda só pode ser ativada após validação explícita do provider, política regional e estado Deallocated."
    }
    precondition {
      condition = contains([
        "australiacentral", "australiacentral2", "australiaeast", "australiasoutheast",
        "brazilsouth", "brazilsoutheast", "canadacentral", "canadaeast", "centralindia",
        "centralus", "eastasia", "eastus", "eastus2", "francecentral", "francesouth",
        "germanywestcentral", "japaneast", "japanwest", "koreacentral", "koreasouth",
        "northcentralus", "northeurope", "norwayeast", "qatarcentral", "southafricanorth",
        "southcentralus", "southindia", "southeastasia", "swedencentral", "switzerlandnorth",
        "switzerlandwest", "uaenorth", "uksouth", "ukwest", "westcentralus", "westeurope",
        "westus", "westus2", "westus3"
      ], lower(var.location))
      error_message = "Microsoft.DevTestLab/schedules não lista esta região; não habilite o schedule sem suporte regional confirmado."
    }
  }
}

resource "azurerm_storage_account" "backups" {
  count                           = var.enable_blob_backups ? 1 : 0
  name                            = var.backup_storage_account_name
  resource_group_name             = azurerm_resource_group.licitahub.name
  location                        = azurerm_resource_group.licitahub.location
  account_tier                    = "Standard"
  account_replication_type        = "LRS"
  min_tls_version                 = "TLS1_2"
  https_traffic_only_enabled      = true
  shared_access_key_enabled       = false
  public_network_access           = "Enabled"
  allow_nested_items_to_be_public = false
  tags                            = var.tags

  network_rules {
    default_action             = "Deny"
    bypass                     = []
    virtual_network_subnet_ids = [azurerm_subnet.licitahub.id]
    ip_rules                   = var.backup_admin_cidr == "" ? [] : [split("/", var.backup_admin_cidr)[0]]
  }

  lifecycle {
    prevent_destroy = true
    precondition {
      condition     = length(trimspace(var.backup_storage_account_name)) > 0
      error_message = "Defina backup_storage_account_name quando enable_blob_backups=true."
    }
    precondition {
      condition     = var.backup_admin_cidr != ""
      error_message = "Defina backup_admin_cidr com o IPv4 /32 do operador Terraform para criar o container sob firewall restrito."
    }
  }
}

resource "azurerm_storage_container" "backups" {
  count                 = var.enable_blob_backups ? 1 : 0
  name                  = var.backup_container_name
  storage_account_id    = azurerm_storage_account.backups[0].id
  container_access_type = "private"
}

resource "azurerm_role_assignment" "backup_writer" {
  count                = var.enable_blob_backups ? 1 : 0
  scope                = azurerm_storage_container.backups[0].id
  role_definition_name = "Storage Blob Data Contributor"
  principal_id         = azurerm_linux_virtual_machine.licitahub.identity[0].principal_id
  principal_type       = "ServicePrincipal"
}

check "valid_network_prefixes" {
  assert {
    condition     = can(cidrhost(var.subnet_address_prefix, 0)) && can(cidrhost(var.vnet_address_space, 0))
    error_message = "Os prefixos IPv4 da VNet e subnet precisam ser válidos."
  }
}
