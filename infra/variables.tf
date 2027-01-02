variable "region" {
  type    = string
  default = "eu-central-1"
}
variable "certificate_arn" {
  type        = string
  description = "ACM certificate for your domain. Login cookies need HTTPS."
}
variable "bedrock_chat_model" {
  type        = string
  description = "Chat model or inference profile id you have enabled in Bedrock."
}
variable "alert_email" {
  type        = string
  description = "Receives alarms and budget warnings."
}
variable "monthly_budget_usd" {
  type    = number
  default = 60
}
variable "image_tag" {
  type    = string
  default = "latest"
}
variable "desired_count" {
  type        = number
  default     = 1
  description = "Set to 0 for the first apply, before an image has been pushed."
}
variable "github_repository" {
  type        = string
  default     = "ayush-1012/deploylens"
  description = "Repository allowed to deploy from GitHub Actions."
}
variable "create_github_oidc_provider" {
  type        = bool
  default     = true
  description = "False if the account already has the GitHub OIDC provider."
}
variable "github_app_secret_arn" {
  type        = string
  default     = ""
  description = "Secrets Manager secret with keys slug, app_id, private_key, client_id, client_secret, webhook_secret."
}
variable "keep_data_on_destroy" {
  type        = bool
  default     = false
  description = "True for real users: database protection and a final snapshot."
}
variable "signup_enabled" {
  type        = bool
  default     = false
  description = "Open sign-up lets anyone spend your Bedrock budget. Turn on to create your account, then off."
}
variable "domain_name" {
  type        = string
  description = "Public host name, matching the certificate. Used in emailed links."
}
variable "route53_zone_id" {
  type        = string
  default     = ""
  description = "If set, a DNS record for domain_name is created in this zone."
}
variable "mail_from" {
  type        = string
  description = "Sender address, verified in Amazon SES."
}
variable "smtp_secret_arn" {
  type        = string
  description = "Secrets Manager secret with the SES SMTP credentials, keys username and password."
}
