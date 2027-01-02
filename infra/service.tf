resource "aws_ecr_repository" "app" {
  name                 = local.name
  image_tag_mutability = "MUTABLE"
  force_delete         = !var.keep_data_on_destroy
  image_scanning_configuration { scan_on_push = true }
}

resource "aws_ecr_lifecycle_policy" "app" {
  repository = aws_ecr_repository.app.name
  policy = jsonencode({ rules = [{ rulePriority = 1, description = "keep 20 images",
    selection = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 20 },
  action = { type = "expire" } }] })
}

resource "aws_cloudwatch_log_group" "app" {
  name              = "/ecs/${local.name}"
  retention_in_days = 30
}

resource "aws_ecs_cluster" "main" {
  name = local.name
}

locals {
  environment = {
    AWS_REGION                        = var.region
    AI_PROVIDER                       = "bedrock"
    BEDROCK_CHAT_MODEL                = var.bedrock_chat_model
    DB_URL                            = "jdbc:postgresql://${aws_db_instance.main.endpoint}/deploylens?sslmode=require"
    SPRING_PROFILES_ACTIVE            = "aws" # real AWS endpoints, not the local stand-ins
    BASE_URL                          = "https://${var.domain_name}"
    MAIL_HOST                         = "email-smtp.${var.region}.amazonaws.com"
    MAIL_PORT                         = "587"
    MAIL_FROM                         = var.mail_from
    SIGNUP_ENABLED                    = tostring(var.signup_enabled)
    QUEUE_URL                         = aws_sqs_queue.jobs.url
    DOCUMENT_BUCKET                   = aws_s3_bucket.documents.bucket
    COOKIE_SECURE                     = "true"
    SERVER_FORWARD_HEADERS_STRATEGY   = "native"
    LOGGING_STRUCTURED_FORMAT_CONSOLE = "ecs"
  }
  github_secrets = var.github_app_secret_arn == "" ? {} : {
    for env, key in {
      GITHUB_APP_SLUG       = "slug"
      GITHUB_APP_ID         = "app_id"
      GITHUB_PRIVATE_KEY    = "private_key"
      GITHUB_CLIENT_ID      = "client_id"
      GITHUB_CLIENT_SECRET  = "client_secret"
      GITHUB_WEBHOOK_SECRET = "webhook_secret"
    } : env => "${var.github_app_secret_arn}:${key}::"
  }
  secrets = merge(local.github_secrets, {
    MAIL_USERNAME     = "${var.smtp_secret_arn}:username::"
    MAIL_PASSWORD     = "${var.smtp_secret_arn}:password::"
    DB_OWNER_USER     = "${aws_db_instance.main.master_user_secret[0].secret_arn}:username::"
    DB_OWNER_PASSWORD = "${aws_db_instance.main.master_user_secret[0].secret_arn}:password::"
    DB_APP_PASSWORD   = aws_secretsmanager_secret.db_app.arn
  })
}

# One image, two services: the web API and the queue worker.
resource "aws_ecs_task_definition" "app" {
  for_each                 = { web = "false", worker = "true" }
  family                   = "${local.name}-${each.key}"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 512
  memory                   = 1024
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn
  runtime_platform {
    cpu_architecture        = "X86_64"
    operating_system_family = "LINUX"
  }
  container_definitions = jsonencode([{
    name         = "app"
    image        = "${aws_ecr_repository.app.repository_url}:${var.image_tag}"
    essential    = true
    stopTimeout  = 60
    portMappings = each.key == "web" ? [{ containerPort = 8080 }] : []
    environment  = [for k, v in merge(local.environment, { WORKER_ENABLED = each.value }) : { name = k, value = v }]
    secrets      = [for k, v in local.secrets : { name = k, valueFrom = v }]
    logConfiguration = {
      logDriver = "awslogs"
      options = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region,
      "awslogs-stream-prefix" = each.key }
    }
  }])
}

resource "aws_ecs_service" "app" {
  for_each        = aws_ecs_task_definition.app
  name            = each.key
  cluster         = aws_ecs_cluster.main.id
  task_definition = each.value.arn
  desired_count   = var.desired_count
  launch_type     = "FARGATE"

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = aws_subnet.public[*].id
    security_groups  = [aws_security_group.app.id]
    assign_public_ip = true
  }

  dynamic "load_balancer" {
    for_each = each.key == "web" ? [1] : []
    content {
      target_group_arn = aws_lb_target_group.web.arn
      container_name   = "app"
      container_port   = 8080
    }
  }

  health_check_grace_period_seconds = each.key == "web" ? 120 : null
  depends_on                        = [aws_lb_listener.https]
}

resource "aws_lb" "main" {
  name                       = local.name
  subnets                    = aws_subnet.public[*].id
  security_groups            = [aws_security_group.alb.id]
  drop_invalid_header_fields = true
}

resource "aws_lb_target_group" "web" {
  name                 = "${local.name}-web"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = aws_vpc.main.id
  deregistration_delay = 30
  # Liveness, not readiness: a database outage must not make ECS replace healthy tasks.
  health_check { path = "/livez" }
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.main.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web.arn
  }
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.main.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "redirect"
    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}
