resource "oci_core_vcn" "licitahub" {
  compartment_id = var.compartment_ocid
  display_name   = "licitahub-vcn"
  cidr_blocks    = [local.vcn_cidr]
  dns_label      = "licitahub"
}

resource "oci_core_internet_gateway" "licitahub" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.licitahub.id
  display_name   = "licitahub-internet-gateway"
  enabled        = true
}

resource "oci_core_route_table" "public" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.licitahub.id
  display_name   = "licitahub-public-routes"

  route_rules {
    destination       = "0.0.0.0/0"
    destination_type  = "CIDR_BLOCK"
    network_entity_id = oci_core_internet_gateway.licitahub.id
  }
}

resource "oci_core_network_security_group" "edge" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.licitahub.id
  display_name   = "licitahub-public-edge"
}

resource "oci_core_network_security_group_security_rule" "ssh_admin" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "INGRESS"
  protocol                  = "6"
  source                    = var.admin_cidr
  source_type               = "CIDR_BLOCK"
  description               = "SSH only from the administrator CIDR"
  tcp_options {
    destination_port_range {
      min = 22
      max = 22
    }
  }
}

resource "oci_core_network_security_group_security_rule" "http_acme" {
  count                     = var.public_web_ingress_enabled ? 1 : 0
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "INGRESS"
  protocol                  = "6"
  source                    = "0.0.0.0/0"
  source_type               = "CIDR_BLOCK"
  description               = "HTTP for ACME challenge and redirect"
  tcp_options {
    destination_port_range {
      min = 80
      max = 80
    }
  }
}

resource "oci_core_network_security_group_security_rule" "https" {
  count                     = var.public_web_ingress_enabled ? 1 : 0
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "INGRESS"
  protocol                  = "6"
  source                    = "0.0.0.0/0"
  source_type               = "CIDR_BLOCK"
  description               = "HTTPS reverse proxy only"
  tcp_options {
    destination_port_range {
      min = 443
      max = 443
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_https" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "6"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "HTTPS for package registries, OCI APIs, PNCP and ACME"
  tcp_options {
    destination_port_range {
      min = 443
      max = 443
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_http" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "6"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "Ubuntu package mirrors when HTTPS is unavailable"
  tcp_options {
    destination_port_range {
      min = 80
      max = 80
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_smtp_submission" {
  count                     = var.smtp_egress_enabled ? 1 : 0
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "6"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "SMTP submission with STARTTLS to the configured mail relay"
  tcp_options {
    destination_port_range {
      min = 587
      max = 587
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_dns_udp" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "17"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "DNS resolution over UDP"
  udp_options {
    destination_port_range {
      min = 53
      max = 53
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_dns_tcp" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "6"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "DNS resolution over TCP"
  tcp_options {
    destination_port_range {
      min = 53
      max = 53
    }
  }
}

resource "oci_core_network_security_group_security_rule" "egress_ntp" {
  network_security_group_id = oci_core_network_security_group.edge.id
  direction                 = "EGRESS"
  protocol                  = "17"
  destination               = "0.0.0.0/0"
  destination_type          = "CIDR_BLOCK"
  description               = "Time synchronization"
  udp_options {
    destination_port_range {
      min = 123
      max = 123
    }
  }
}

resource "oci_core_security_list" "private_ingress" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.licitahub.id
  display_name   = "licitahub-no-direct-service-ingress"
}

resource "oci_core_subnet" "public" {
  compartment_id             = var.compartment_ocid
  vcn_id                     = oci_core_vcn.licitahub.id
  display_name               = "licitahub-public-subnet"
  cidr_block                 = local.subnet_cidr
  route_table_id             = oci_core_route_table.public.id
  security_list_ids          = [oci_core_security_list.private_ingress.id]
  prohibit_public_ip_on_vnic = false
  dns_label                  = "app"
}

resource "oci_core_instance" "app" {
  compartment_id      = var.compartment_ocid
  availability_domain = var.availability_domain
  display_name        = "licitahub-arm64"
  shape               = "VM.Standard.A1.Flex"

  shape_config {
    ocpus         = var.instance_ocpus
    memory_in_gbs = var.instance_memory_gb
  }

  create_vnic_details {
    subnet_id        = oci_core_subnet.public.id
    assign_public_ip = true
    nsg_ids          = [oci_core_network_security_group.edge.id]
    hostname_label   = "licitahub"
  }

  source_details {
    source_type                     = "image"
    source_id                       = var.ubuntu_arm64_image_ocid
    boot_volume_size_in_gbs         = var.boot_volume_gb
    is_preserve_boot_volume_enabled = true
  }

  metadata = {
    ssh_authorized_keys = trimspace(file(var.ssh_public_key_path))
    user_data = base64encode(templatefile("${path.module}/../../deploy/server/cloud-init.yaml.tftpl", {
      admin_cidr                 = var.admin_cidr
      public_web_ingress_enabled = var.public_web_ingress_enabled
    }))
  }

  lifecycle { prevent_destroy = true }
}

resource "oci_core_volume" "persistent_data" {
  compartment_id      = var.compartment_ocid
  availability_domain = var.availability_domain
  display_name        = "licitahub-persistent-data"
  size_in_gbs         = var.data_volume_gb
  vpus_per_gb         = 10
  lifecycle { prevent_destroy = true }
}

resource "oci_core_volume_attachment" "persistent_data" {
  attachment_type = "paravirtualized"
  instance_id     = oci_core_instance.app.id
  volume_id       = oci_core_volume.persistent_data.id
  display_name    = "licitahub-persistent-data"
}

resource "oci_objectstorage_bucket" "encrypted_backups" {
  count          = var.create_private_backup_bucket ? 1 : 0
  compartment_id = var.compartment_ocid
  namespace      = var.object_storage_namespace
  name           = var.backup_bucket_name
  access_type    = "NoPublicAccess"
  storage_tier   = "Standard"
  freeform_tags  = { application = "licitahub", purpose = "encrypted-backup" }
  lifecycle { prevent_destroy = true }
}

resource "oci_objectstorage_object_lifecycle_policy" "encrypted_backup_retention" {
  count     = var.create_private_backup_bucket ? 1 : 0
  namespace = var.object_storage_namespace
  bucket    = oci_objectstorage_bucket.encrypted_backups[0].name

  rules {
    action      = "DELETE"
    is_enabled  = true
    name        = "expire-old-encrypted-backups"
    target      = "objects"
    time_amount = var.backup_retention_days
    time_unit   = "DAYS"

    object_name_filter {
      inclusion_prefixes = ["licitahub-"]
    }
  }
}
