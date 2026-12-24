---
layout: doc
title: "وبلاگ"
seoTitle: "وبلاگ Rahdar: کار با کافکا، RabbitMQ و Artemis"
description: "نوشته‌های فنی سازندگان Rahdar دربارهٔ نگه‌داری کافکا، RabbitMQ و ActiveMQ Artemis در production."
outline: false
---

<script setup>
import { data } from '../../blog/posts.data.ts'
const posts = data.filter((p) => p.locale === 'fa')
</script>

# وبلاگ {#blog}

اینجا از چیزهایی می‌نویسیم که موقع نگه‌داری بروکرها در production یاد گرفته‌ایم، و از اینکه Rahdar چطور ساخته شده و چرا این‌طور کار می‌کند. اگر می‌خواهید نوشته‌های تازه را از دست ندهید، [فید Atom](/fa/blog/feed.xml) را دنبال کنید.

<ol class="blog-list">
  <li v-for="post in posts" :key="post.url">
    <time :datetime="post.date">{{ post.date }}</time>
    <a :href="post.url">{{ post.title }}</a>
    <p>{{ post.description }}</p>
  </li>
</ol>
