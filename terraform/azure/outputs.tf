output "resource_group_name" {
  value = azurerm_resource_group.licitahub.name
}

output "vm_id" {
  value = azurerm_linux_virtual_machine.licitahub.id
}

output "public_ip_address" {
  value       = azurerm_public_ip.licitahub.ip_address
  description = "Atribuído para SSH restrito; HTTP/HTTPS permanecem fechados por padrão."
}

output "ssh_command" {
  value       = "ssh -i <private-key-path> ${var.admin_username}@${azurerm_public_ip.licitahub.ip_address}"
  description = "Use somente a chave privada local e o IP /32 autorizado no NSG."
}

output "managed_identity_principal_id" {
  value       = azurerm_linux_virtual_machine.licitahub.identity[0].principal_id
  description = "Principal da identidade gerenciada da VM; recebe somente as roles explicitamente habilitadas."
}

output "persistent_data_disk_id" {
  value = azurerm_managed_disk.persistent_data.id
}

output "backup_container_name" {
  value       = var.enable_blob_backups ? azurerm_storage_container.backups[0].name : null
  description = "Nulo quando o backup Azure Blob está desabilitado."
}
