import { ApiError } from '../../kernel/api/request.ts';

/** Whether the error is Kafka refusing the account an access control read, with the ACL it needs named in its detail. */
export function isKafkaAclRefusal(error: unknown): boolean {
  return error instanceof ApiError && error.type.endsWith('/kafka-acl-refused');
}
