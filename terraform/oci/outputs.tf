output "instance_id" {
  value = oci_core_instance.app.id
}
output "public_ip" {
  value       = oci_core_instance.app.public_ip
  description = "IP dinâmico; não é domínio nem homologação pública."
}
output "persistent_volume_id" {
  value = oci_core_volume.persistent_data.id
}
output "backup_bucket_name" {
  value       = var.create_private_backup_bucket ? oci_objectstorage_bucket.encrypted_backups[0].name : null
  description = "Nulo enquanto o bucket opcional estiver desabilitado."
}
