---
layout: doc
title: وبلاگ
description: یادداشت‌های فنی دربارهٔ اجرای Apache Kafka، RabbitMQ و ActiveMQ Artemis در محیط production، از سازندگان Rahdar.
outline: false
---

<script setup>
import { data } from '../../blog/posts.data.ts'
const posts = data.filter((p) => p.locale === 'fa')
</script>

# وبلاگ {#blog}

اینجا می‌نویسیم Rahdar چطور ساخته شده و چرا این‌طور رفتار می‌کند، و آنچه هنگام نگه‌داری بروکرها در production یاد گرفته‌ایم. برنامهٔ انتشار ثابتی نداریم: هر وقت نوشته‌ای ارزش خواندن داشته باشد، منتشر می‌شود. برای دنبال‌کردن، از [فید Atom](/fa/blog/feed.xml) استفاده کنید.

<ol class="blog-list">
  <li v-for="post in posts" :key="post.url">
    <time :datetime="post.date">{{ post.date }}</time>
    <a :href="post.url">{{ post.title }}</a>
    <p>{{ post.description }}</p>
  </li>
</ol>
